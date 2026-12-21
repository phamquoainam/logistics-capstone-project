package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierPickupCommands;
import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.PickupTeamReads;
import com.elogistic.backend.dispatch.api.CourierPickupReads.*;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** Transport fixtures only. Real grant, source and transaction coverage is separate. */
class CourierPickupHttpTests {
    private final UUID id = UUID.randomUUID(), site = UUID.randomUUID();
    private final Object tx = new Object();
    private boolean active, denied, lateDenial;
    private final CourierAdmission.Context context = new CourierAdmission.Context(UUID.randomUUID(), UUID.randomUUID(),
            new CourierAdmission.Subject(UUID.randomUUID(), "Synthetic", 1));
    private final CourierAdmission admission = new CourierAdmission() {
        public <T> T execute(String credential, UUID requestId, Function<Context,T> work) {
            assertEquals("test", credential);
            assertEquals(context.requestId(), requestId);
            if (denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            active = true;
            try {
                T value = work.apply(context);
                if (lateDenial) throw new org.springframework.transaction.UnexpectedRollbackException("test");
                return value;
            } finally { active = false; }
        }
        public void meaningfulAction(Context observed) { requireCurrent(observed); actions++; }
        public void requireCurrent(Context observed) {
            if (observed != context || !active) throw new IllegalStateException();
        }
        public void requireCurrent(Context observed, Object resource) {
            requireCurrent(observed);
            assertSame(tx, resource);
        }
    };

    private CourierPickupHttp http(CourierPickupReads source) {
        return new CourierPickupHttp(admission, () -> new StaffRequestContext.Request(context.requestId(), "test"), source);
    }

    private Detail task(UUID assignmentId) {
        var start = Instant.parse("2026-12-16T01:00:00Z");
        return new Detail(new Ref(assignmentId, 1), site, UUID.randomUUID(),
                new Slot(new Ref(UUID.randomUUID(), 5), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh")),
                List.of(new Parcel(UUID.randomUUID(), UUID.randomUUID()), new Parcel(UUID.randomUUID(), null)),
                new PickupAddress("Synthetic", "Ward", "Province"));
    }

    private CourierPickupHttp listSource(UUID cursor, int size, Page response) {
        return http(new CourierPickupReads() {
            public Detail detail(DeliveryAssignments.CourierAccess access, UUID assignment) {
                return fail("detail not permitted");
            }
            public Page list(DeliveryAssignments.CourierAccess access, UUID after, int limit) {
                access.requireCurrent(tx);
                assertEquals(context.actor().accountId(), access.accountId());
                assertEquals(cursor, after);
                assertEquals(size, limit);
                return response;
            }
        });
    }

    @Test void pickupTeamOnlyProjectsShiftWorkAndCountsAtServerTime() {
        var endpoint = new PickupTeamHttp(admission, () -> new StaffRequestContext.Request(context.requestId(), "test"),
                (actor, station) -> {
                    actor.requireCurrent(tx);
                    assertEquals(site,station);
                    assertEquals(context.actor().accountId(),actor.accountId());
                    var due = new PickupTeamReads.Task(id, now.minusSeconds(300), now, "UTC", 2);
                    var later = new PickupTeamReads.Task(UUID.randomUUID(), now, now.plusSeconds(60), "UTC", 1);
                    return new PickupTeamReads.Workload("DEMO",now,List.of(
                            new PickupTeamReads.Member("Lan",List.of(due,later)),new PickupTeamReads.Member("Mai",List.of())));
                });
        var query = new MockHttpServletRequest();
        query.addParameter("stationId",site.toString());
        var result = endpoint.team(query);
        assertFalse(active);
        assertEquals(0,actions);
        assertEquals("no-store",result.getHeaders().getCacheControl());
        var team = result.getBody();
        assertEquals(2,team.openCount());
        assertEquals(1,team.overdueCount());
        assertEquals(0,team.members().getLast().openCount());
        var json = JsonMapper.builder().build().valueToTree(team);
        assertEquals(Set.of("teamCode","members","openCount","overdueCount"),Set.copyOf(json.propertyNames()));
        var member=json.path("members").get(0);
        assertEquals(Set.of("displayName","tasks","openCount","overdueCount"),Set.copyOf(member.propertyNames()));
        assertEquals(Set.of("assignmentId","slot","parcelCount"),Set.copyOf(member.path("tasks").get(0).propertyNames()));
        assertFalse(json.toString().contains(site.toString()));
        assertFalse(team.toString().contains("Lan"));
        lateDenial = true;
        rejects(503, () -> endpoint.team(query));
    }

    @Test void pickupTeamRejectsClientScopeSpoofingMissingIssuerAndExpiredLeader() {
        var endpoint = new PickupTeamHttp(admission, () -> new StaffRequestContext.Request(context.requestId(),"test"),
                (actor,station) -> { throw new CourierSites.ScopeChanged(); });
        var query = new MockHttpServletRequest();
        rejects(400, () -> endpoint.team(query));
        query.addParameter("stationId",site.toString());
        rejects(403, () -> endpoint.team(query));
        var absent = new PickupTeamHttp(admission, () -> new StaffRequestContext.Request(context.requestId(),"test"),
                (actor,station) -> null);
        rejects(503, () -> absent.team(query));
        for (var field : List.of("leader","member","teamCode","stationId","asOf","shift")) {
            query.addParameter(field,id.toString());
            rejects(400, () -> endpoint.team(query));
            query.removeParameter(field);
            query.setParameter("stationId",site.toString());
        }
        query.addHeader("Idempotency-Key",id.toString());
        rejects(400, () -> endpoint.team(query));
        denied=true;
        rejects(401, () -> endpoint.team(query));
    }

    @Test void handoversUseOriginalCourierAndOnlyExposeVerifiedStationReceipt() {
        var parcelId = UUID.randomUUID();
        var receiptId = UUID.randomUUID();
        var seen = new MockHttpServletRequest();
        seen.addParameter("stationId", site.toString());
        seen.addParameter("state", "RECEIVED");
        var row = new Handover(id, 2, site, List.of(parcelId), "2026-12-16T10:01:00+07:00",
                receiptId, "2026-12-16T03:02:00.123456Z");
        var handler = http(new CourierPickupReads() {
            public Detail detail(DeliveryAssignments.CourierAccess access, UUID assignment) { return fail(); }
            public Handovers handovers(DeliveryAssignments.CourierAccess access, UUID station, HandoverState state,
                                        UUID after, int limit) {
                access.requireCurrent(tx);
                assertEquals(context.actor().accountId(), access.accountId());
                assertEquals(site, station);
                assertNull(after);
                assertEquals(25, limit);
                return new Handovers(List.of(row), null);
            }
        });
        var result = handler.handovers(seen);
        assertEquals("no-store", result.getHeaders().getCacheControl());
        var body = JsonMapper.builder().build().valueToTree(result.getBody());
        assertEquals(Set.of("stationId","state","items","nextAfter"), body.propertyNames());
        var first = body.get("items").get(0);
        assertEquals(Set.of("assignmentId","assignmentVersion","stationId","parcelIds","collectedAt",
                "receiptId","receivedAt"), first.propertyNames());
        assertEquals(receiptId.toString(), first.get("receiptId").asString());
        assertEquals("2026-12-16T03:01:00Z", first.get("collectedAt").asString());
        assertFalse(result.getBody().toString().contains(parcelId.toString()));
        lateDenial = true;
        rejects(503, () -> handler.handovers(seen));
        lateDenial = false;
        seen.setParameter("state", "PENDING");
        rejects(503, () -> handler.handovers(seen));
        rejects(503, () -> http((a,b) -> fail()).handovers(seen));
        seen.addParameter("courierId", id.toString());
        rejects(400, () -> handler.handovers(seen));
        seen.removeParameter("courierId");
        seen.setParameter("state", "OPEN");
        rejects(400, () -> handler.handovers(seen));
        seen.removeParameter("stationId");
        rejects(400, () -> handler.handovers(seen));
        denied = true;
        rejects(401, () -> handler.handovers(seen));
    }

    @Test void handoverRejectsPartialReceiptMixedStationAndNonProgressingPage() {
        var start = "2026-12-16T03:01:00Z";
        var parcelIds = List.of(UUID.randomUUID());
        var row = new Handover(id, 1, site, parcelIds, start, null, null);
        var page = new Handovers(List.of(row), id);
        page.verify(site, HandoverState.PENDING, null, 1);
        assertThrows(IllegalStateException.class, () -> page.verify(site, HandoverState.RECEIVED, null, 1));
        assertThrows(IllegalStateException.class, () -> page.verify(site, HandoverState.PENDING, id, 1));
        assertThrows(IllegalStateException.class, () -> page.verify(site, HandoverState.PENDING, null, 2));
        assertThrows(IllegalStateException.class, () -> page.verify(id, HandoverState.PENDING, null, 1));
        assertThrows(IllegalStateException.class, () -> new Handover(id,1,site,parcelIds,start,id,null));
        assertThrows(IllegalStateException.class, () -> new Handover(id,1,site,parcelIds,start,null,start));
        assertThrows(IllegalStateException.class, () -> new Handover(id,1,site,parcelIds,start,id,"2026-12-15T01:00:00Z"));
        var duplicate = new Handover(id,1,site,List.of(id,id),start,null,null);
        assertThrows(IllegalStateException.class, () -> new Handovers(List.of(duplicate),null)
                .verify(site, HandoverState.PENDING,null,1));
    }

    @Test void listUsesCurrentCourierWithoutAddressOrShipmentAndRechecksLateRollback() {
        var cursor = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
        var next = UUID.fromString("80000000-0000-0000-0000-000000000000");
        var page = new Page(List.of(new Summary(new Ref(next, 3), site, task(next).slot(), 2)), next);
        var handler = listSource(cursor, 1, page);
        var request = new MockHttpServletRequest();
        request.addParameter("after", cursor.toString());
        request.addParameter("limit", "1");
        var reply = handler.list(request);
        assertFalse(active);
        assertEquals("no-store", reply.getHeaders().getCacheControl());
        var mapper = JsonMapper.builder().build();
        var body = mapper.readTree(mapper.writeValueAsBytes(reply.getBody()));
        assertEquals(Set.of("items","nextAfter"), body.propertyNames());
        assertEquals(next.toString(), body.get("nextAfter").asString());
        var first = body.get("items").get(0);
        assertEquals(Set.of("assignmentId","assignmentVersion","stationId","slot","parcelCount","state"), first.propertyNames());
        assertEquals("OPEN", first.get("state").asString());
        assertEquals(2, first.get("parcelCount").asInt());
        lateDenial = true;
        rejects(503, () -> handler.list(request));
    }

    @Test void listRejectsForgedScopeDuplicateParametersAndInvalidCursors() {
        var handler = http((access, selected) -> fail("detail not permitted"));
        for (String field : List.of("courierId", "stationId", "after", "limit")) {
            var request = new MockHttpServletRequest();
            request.addParameter(field, "bad");
            rejects(400, () -> handler.list(request));
        }
        var repeated = new MockHttpServletRequest();
        repeated.addParameter("limit", "2", "3");
        rejects(400, () -> handler.list(repeated));
        denied = true;
        rejects(401, () -> handler.list(repeated));
    }

    @Test void missingSourceCannotMasqueradeAsEmptyOrIssueAnInvalidPage() {
        var request = new MockHttpServletRequest();
        rejects(503, () -> http((access, selected) -> fail("unexpected detail")).list(request));
        var empty = listSource(null, 25, new Page(List.of(), null)).list(request);
        assertTrue(empty.getBody().items().isEmpty());
        assertNull(empty.getBody().nextAfter());
        var row = new Summary(new Ref(id, 1), site, task(id).slot(), 2);
        for (var bad : List.of(new Page(List.of(row), id), new Page(List.of(row, row), null),
                new Page(List.of(), id)))
            rejects(503, () -> listSource(null, 25, bad).list(request));
    }

    @Test void detailUsesLiveNativeIdentityAndOnlyReturnsApprovedFieldsAfterCommit() {
        var escaped = new ArrayList<DeliveryAssignments.CourierAccess>();
        var reply = http((access, selected) -> {
            escaped.add(access);
            access.requireCurrent(tx);
            assertEquals(context.actor().accountId(), access.accountId());
            assertEquals(context.sessionId(), access.sessionId());
            assertEquals(context.actor().securityVersion(), access.securityVersion());
            assertEquals(context.requestId(), access.requestId());
            assertEquals(id, selected);
            return task(selected);
        }).detail(id.toString(), new MockHttpServletRequest());
        assertFalse(active);
        assertThrows(IllegalStateException.class, () -> escaped.getFirst().accountId());
        assertEquals("no-store", reply.getHeaders().getCacheControl());
        assertEquals("\"1\"", reply.getHeaders().getETag());
        var mapper = JsonMapper.builder().build();
        var body = mapper.readTree(mapper.writeValueAsBytes(reply.getBody()));
        assertEquals(Set.of("assignmentId", "assignmentVersion", "stationId", "slot", "state",
                "parcelCount", "shipmentId", "parcels", "pickupAddress"), body.propertyNames());
        assertEquals("OPEN", body.get("state").asString());
        assertEquals(2, body.get("parcelCount").asInt());
        assertEquals(Set.of("start", "end", "zone"), body.get("slot").propertyNames());
        assertEquals(Set.of("addressLine", "locality", "administrativeArea"), body.get("pickupAddress").propertyNames());
        assertEquals(Set.of("parcelId", "scanId"), body.get("parcels").get(0).propertyNames());
        assertTrue(body.get("parcels").get(1).get("scanId").isNull());
        assertEquals("CourierPickupDetail[redacted]", reply.getBody().toString());
    }

    @Test void detailRejectsBodyQueryAndInvalidLocatorAfterSessionAdmission() {
        var handler = http((access, selected) -> fail("unexpected detail read"));
        var query = new MockHttpServletRequest();
        query.addParameter("actor", UUID.randomUUID().toString());
        var body = new MockHttpServletRequest();
        body.setContent(new byte[]{1});
        var transfer = new MockHttpServletRequest();
        transfer.addHeader("Transfer-Encoding", "chunked");
        for (var request : List.of(query, body, transfer))
            assertEquals(400, assertThrows(CustomerProfileHttp.HttpProblem.class,
                    () -> handler.detail(id.toString(), request)).status);
        assertEquals(400, assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> handler.detail("bad", new MockHttpServletRequest())).status);
        denied = true;
        assertEquals(401, assertThrows(CustomerProfileHttp.HttpProblem.class, () -> handler.detail("bad", query)).status);
    }

    private void rejected(int status, CourierPickupReads source) {
        var failure = assertThrows(CustomerProfileHttp.HttpProblem.class,
                () -> http(source).detail(id.toString(), new MockHttpServletRequest()));
        assertEquals(status, failure.status);
        assertFalse(failure.getMessage().contains("Synthetic"));
    }

    @Test void foreignMissingAndRevokedTasksCannotDiscloseAnAddress() {
        rejected(404, (access, selected) -> { throw new NotFound(); });
        rejected(403, (access, selected) -> { throw new CourierSites.ScopeChanged(); });
        rejected(503, (access, selected) -> null);
        rejected(503, (access, selected) -> task(UUID.randomUUID()));
        rejected(503, (access, selected) -> { throw new IllegalStateException("Synthetic"); });
    }

    @Test void rollbackAfterProjectionCannotReturnPrivateDetail() {
        lateDenial = true;
        rejected(503, (access, selected) -> task(selected));
    }

    private final UUID key = UUID.randomUUID(), parcel = UUID.randomUUID(), shipment = UUID.randomUUID();
    private final UUID scan = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-16T01:05:00Z");
    private final String label = "AP-P-" + "a".repeat(32);
    private final String failure = "{\"reason\":\"SENDER_ABSENT\"}";
    private final Set<String> common = Set.of("operationKey","assignmentId","assignmentVersion","recordedAt","kind");
    private int writes, lookups, actions;
    private Command submitted;
    private CommandReceipt saved;
    private RuntimeException rejection;
    private final CourierPickupCommandsHttp commands = new CourierPickupCommandsHttp(admission,
            () -> new StaffRequestContext.Request(context.requestId(), "test"), new CourierPickupCommands() {
        private void require(DeliveryAssignments.CourierAccess access, UUID assignmentId, UUID operation) {
            access.requireCurrent(tx);
            assertEquals(context.actor().accountId(), access.accountId());
            assertEquals(id, assignmentId);
            assertEquals(key, operation);
            if (rejection != null) throw rejection;
        }
        public CommandReceipt execute(DeliveryAssignments.CourierAccess access, Ref ref, UUID operation, Command input) {
            writes++;
            require(access, ref.id(), operation);
            assertEquals(2, ref.version());
            submitted = input;
            return saved;
        }
        public CommandReceipt lookup(DeliveryAssignments.CourierAccess access, UUID assignmentId, UUID operation) {
            lookups++;
            require(access, assignmentId, operation);
            return saved;
        }
    });

    private MockHttpServletRequest request(String body) {
        var http = new MockHttpServletRequest();
        http.addHeader("Idempotency-Key", key.toString());
        http.addHeader("If-Match", "\"2\"");
        http.setContent(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return http;
    }

    private void rejects(int status, Runnable call) {
        var error = assertThrows(CustomerProfileHttp.HttpProblem.class, call::run);
        assertEquals(status, error.status);
        assertFalse(error.getMessage().contains(label));
    }

    @Test void nativeScanRecoveryReturnsOnlyCommittedBindingAndNeverSubmits() {
        saved = new CommandReceipt(key, id, 2, Kind.SCAN, now, scan, parcel, null);
        var http = request("{\"parcelId\":\"" + parcel + "\",\"shipmentId\":\"" + shipment
                + "\",\"barcode\":\"" + label + "\"}");
        var posted = commands.scan(id.toString(), http);
        assertEquals(new Scan(new com.elogistic.backend.orders.api.StationParcelReads.Binding(parcel,shipment), label), submitted);
        assertFalse(submitted.toString().contains(label));
        assertFalse(active);
        var read = commands.recover(id.toString(), key.toString(), new MockHttpServletRequest());
        assertEquals(posted, read);
        assertEquals("no-store", read.getHeaders().getCacheControl());
        assertEquals("\"2\"", read.getHeaders().getETag());
        assertEquals(Map.of("operationKey",key, "assignmentId",id, "assignmentVersion",2L, "kind","SCAN",
                "recordedAt",now.toString(), "scanId",scan, "parcelId",parcel), read.getBody());
        assertEquals(1, actions);
        assertEquals(1, writes);
        assertEquals(1, lookups);
    }

    @Test void collectionAndFailureReturnOnlyTheirOwnOutcome() {
        var second = UUID.randomUUID();
        saved = new CommandReceipt(key, id, 2, Kind.COLLECT, now, null, null, null);
        var accepted = commands.collect(id.toString(), request("{\"received\":true,\"scanIds\":[\"" + scan
                + "\",\"" + second + "\"]}"));
        assertEquals(new Confirm(true, List.of(scan,second)), submitted);
        assertEquals(common, accepted.getBody().keySet());
        assertEquals("COLLECT", accepted.getBody().get("kind"));
        for (var reason : Reason.values()) {
            saved = new CommandReceipt(key, id, 2, Kind.FAIL, now, null, null, reason);
            var body = commands.failure(id.toString(), request("{\"reason\":\"" + reason + "\"}")).getBody();
            assertEquals(new Fail(reason), submitted);
            assertEquals("FAIL", body.get("kind"));
            assertEquals(reason.name(), body.get("reason"));
            assertTrue(body.keySet().containsAll(common));
            assertEquals(common.size() + 1, body.size());
        }
    }

    @Test void commandInputsRejectForgedFieldsDuplicatesAndMissingPreconditions() {
        for (var json : List.of(failure + "{}", "{\"reason\":\"UNKNOWN\"}", "{\"reason\":1}",
                "{\"reason\":\"SENDER_ABSENT\",\"reason\":\"SENDER_ABSENT\"}",
                "{\"reason\":\"INACCESSIBLE\",\"actor\":\"fake\"}"))
            rejects(400, () -> commands.failure(id.toString(), request(json)));
        for (var json : List.of("{\"received\":true,\"scanIds\":[]}", "{\"received\":false,\"scanIds\":[\"" + scan + "\"]}",
                "{\"received\":true,\"scanIds\":[\"" + scan + "\",\"" + scan + "\"]}"))
            rejects(400, () -> commands.collect(id.toString(), request(json)));
        rejects(400, () -> commands.scan(id.toString(), request("{\"parcelId\":\"" + parcel
                + "\",\"shipmentId\":\"" + shipment + "\",\"barcode\":\"manual\"}")));
        for (String name : List.of("Idempotency-Key", "If-Match")) {
            var empty = request(failure);
            empty.removeHeader(name);
            rejects(name.equals("If-Match") ? 428 : 400, () -> commands.failure(id.toString(), empty));
            var duplicate = request(failure);
            duplicate.addHeader(name, duplicate.getHeader(name));
            rejects(400, () -> commands.failure(id.toString(), duplicate));
        }
        var query = request(failure);
        query.addParameter("site", site.toString());
        rejects(400, () -> commands.failure(id.toString(), query));
        rejects(400, () -> commands.recover(id.toString(), key.toString(), request(failure)));
        assertEquals(0, writes + lookups);
    }

    @Test void unreadableRequestDoesNotEnterDispatchOrReportADeliveryOutage() throws Exception {
        var stream = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(stream.getInputStream()).thenThrow(new java.io.IOException());
        var detail = http((access, selected) -> fail("unexpected read"));
        for (Runnable call : List.<Runnable>of(() -> detail.detail(id.toString(), stream),
                () -> commands.recover(id.toString(), key.toString(), stream))) {
            var error = assertThrows(CustomerProfileHttp.HttpProblem.class, call::run);
            assertEquals(503, error.status);
            assertEquals("PICKUP_UNAVAILABLE", error.code);
        }
        assertEquals(0, writes + lookups);
    }

    @Test void unknownDeniedStaleAndUnavailableAreNeverAutomaticRetries() {
        Runnable read = () -> commands.recover(id.toString(), key.toString(), new MockHttpServletRequest());
        rejection = new NotFound();
        rejects(404, read);
        rejection = new CourierSites.ScopeChanged();
        rejects(403, read);
        rejection = new IllegalStateException(label);
        rejects(503, read);
        rejection = new Rejected(Code.IDEMPOTENCY_CONFLICT);
        rejects(409, read);
        rejection = new Rejected(Code.STATE_CONFLICT);
        var closed = assertThrows(CustomerProfileHttp.HttpProblem.class, read::run);
        assertEquals(409, closed.status);
        assertEquals("STATE_CONFLICT", closed.getMessage());
        var response = new MockHttpServletResponse();
        response.setHeader("X-Request-Id", context.requestId().toString());
        var result = new OnboardingHttpErrors().malformed(closed, response);
        assertEquals(409, result.getStatusCode().value());
        assertEquals("no-store", result.getHeaders().getCacheControl());
        assertEquals(Map.of("requestId", context.requestId().toString(), "message", "Request rejected.",
                "code", "STATE_CONFLICT"), result.getBody());
        denied = true;
        rejects(401, read);
        assertEquals(0, writes);
        assertEquals(5, lookups);
        denied = false;
        rejection = new Rejected(Code.PRECONDITION_STALE);
        rejects(412, () -> commands.failure(id.toString(), request(failure)));
        rejection = new Rejected(Code.STATE_CONFLICT);
        rejects(409, () -> commands.failure(id.toString(), request(failure)));
        assertEquals(0, actions);
    }

    @Test void wrongReceiptAndLateRollbackNeverReportSuccess() {
        Runnable send = () -> commands.failure(id.toString(), request(failure));
        for (var wrong : List.of(
                new CommandReceipt(UUID.randomUUID(), id, 2, Kind.FAIL, now, null, null, Reason.SENDER_ABSENT),
                new CommandReceipt(key, UUID.randomUUID(), 2, Kind.FAIL, now, null, null, Reason.SENDER_ABSENT),
                new CommandReceipt(key, id, 3, Kind.FAIL, now, null, null, Reason.SENDER_ABSENT),
                new CommandReceipt(key, id, 2, Kind.FAIL, now, null, null, Reason.INACCESSIBLE),
                new CommandReceipt(key, id, 2, Kind.COLLECT, now, null, null, null))) {
            saved = wrong;
            rejects(503, send);
        }
        assertEquals(0, actions);
        saved = new CommandReceipt(key, id, 2, Kind.FAIL, now, null, null, Reason.SENDER_ABSENT);
        lateDenial = true;
        rejects(503, send);
        rejects(503, () -> commands.recover(id.toString(), key.toString(), new MockHttpServletRequest()));
    }
}
