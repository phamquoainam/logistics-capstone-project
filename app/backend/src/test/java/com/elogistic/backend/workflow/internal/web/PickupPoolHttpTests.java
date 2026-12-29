package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.PickupDispatcher;
import com.elogistic.backend.dispatch.api.PickupPoolReads;
import com.elogistic.backend.dispatch.api.PickupPoolReads.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.workflow.internal.PickupPoolWorkflow;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupPoolHttpTests {
    private final Ref station = new Ref(randomUUID(), 3);
    private final String site = station.id().toString();
    private final Instant at = Instant.parse("2026-12-16T10:01:02.123456Z");
    private final PoolCursor after = new PoolCursor(at, randomUUID());
    private final Slot slot = new Slot(new Ref(randomUUID(),1), at, at.plusSeconds(60), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Row row = new Row(new Ref(randomUUID(),2),slot,2,new PoolArea("Test locality", "Test province"));
    private final Object resource = new Object();
    private final OperationalStaffAdmission.Context issued = new OperationalStaffAdmission.Context(randomUUID(),randomUUID(),
            new OperationalStaffAdmission.Subject(randomUUID(),"Test",2));
    private Page page = new Page(station,List.of(row),new PoolCursor(at.plusSeconds(1),row.request().id()));
    private Query seen;
    private boolean active, rollback, denied, revoked, revokeDuringLookup, noSource, ineligible;
    private int lookups;
    private final OperationalStaffAdmission ops = new OperationalStaffAdmission() {
        public <T> T execute(String token, UUID request, Function<Context,T> work) {
            assertEquals("scoped",token);
            assertEquals(issued.requestId(),request);
            if (denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            active = true;
            try {
                var value = work.apply(issued);
                if (rollback) throw new org.springframework.transaction.UnexpectedRollbackException("TEST");
                return value;
            } finally { active = false; }
        }
        public void requireCurrent(Context context) { assertTrue(active); assertSame(issued,context); }
        public void requireCurrent(Context context, Object tx) {
            requireCurrent(context);
            assertSame(resource,tx);
            if (revoked) throw new CourierSites.ScopeChanged();
        }
        @Override public Optional<String> pickupCourierDisplayName(Context context, Object tx, UUID courier) {
            requireCurrent(context,tx);
            assertEquals(target.id(), courier);
            lookups++;
            if (revokeDuringLookup) revoked = true;
            if (noSource) return null;
            return ineligible ? Optional.empty() : Optional.of(target.displayName());
        }
        public void meaningfulAction(Context context) { requireCurrent(context); actions++; }
    };
    private int actions;
    private final UUID recoveryKey=randomUUID();
    private final Recovery proposed=new Recovery(randomUUID(),row.request().id(),row.request().version(),
            slot.start(),slot.end(),slot.zone().getId());
    private Candidates requested;
    private final Courier target = new Courier(randomUUID(), "Test Courier");
    private Options options = new Options(station, row.request(), List.of(target), null);
    private final PickupPoolHttp http = new PickupPoolHttp(new PickupPoolWorkflow(ops,new PickupPoolReads() {
        public List<Recovery> recoveries(PickupDispatcher dispatcher, Ref site) {
            dispatcher.requireCurrent(resource);
            assertEquals(station,site);
            return List.of(proposed);
        }
        public Recovery confirm(PickupDispatcher dispatcher, Ref site, UUID consent, UUID key) {
            dispatcher.requireCurrent(resource);
            if (!site.equals(station)) throw new CourierSites.ScopeChanged();
            assertEquals(recoveryKey,key);
            assertEquals(proposed.consentId(),consent);
            return proposed;
        }
        public Page list(PickupDispatcher dispatcher, Query query) {
            dispatcher.requireCurrent(resource);
            assertEquals(issued.actor().accountId(),dispatcher.accountId());
            seen = query;
            return page;
        }
        public Options candidates(PickupDispatcher dispatcher, Candidates query) {
            dispatcher.requireCurrent(resource);
            requested = query;
            var name = dispatcher.pickupCourierDisplayName(resource, target.id());
            if (name.isEmpty()) return new Options(station,row.request(),List.of(),null);
            assertEquals(target.displayName(),name.get());
            return options;
        }
    }), () -> new StaffRequestContext.Request(issued.requestId(),"scoped"));

    @Test void recoveryUsesCurrentStationAndOriginalConsentAndNeverActsOnRead() {
        var options=http.recoveries(site,query());
        assertEquals(List.of(proposed),options.getBody());
        assertEquals("no-store",options.getHeaders().getCacheControl());
        assertEquals(0,actions);
        var input = confirmation("{\"stationVersion\":3}");
        var receipt=http.confirm(site, proposed.consentId().toString(), input);
        assertEquals("no-store",receipt.getHeaders().getCacheControl());
        assertEquals(proposed,receipt.getBody());
        assertEquals(1,actions);
    }

    @Test void recoveryRejectsForgedAuthorityWrongScopeAndRevocation() {
        var consent=proposed.consentId().toString();
        assertEquals(400,assertThrows(CustomerProfileHttp.HttpProblem.class, () ->
            http.confirm(site,consent,confirmation("{\"stationVersion\":3,\"senderAgreed\":true}"))).status);
        assertEquals(403,assertThrows(CustomerProfileHttp.HttpProblem.class, () ->
            http.confirm(site,consent,confirmation("{\"stationVersion\":4}"))).status);
        revoked=true;
        assertEquals(403,assertThrows(CustomerProfileHttp.HttpProblem.class, () ->
            http.confirm(site,consent,confirmation("{\"stationVersion\":3}"))).status);
        assertEquals(0,actions);
    }

    private MockHttpServletRequest confirmation(String json) {
        var input=new MockHttpServletRequest();
        input.addHeader("Idempotency-Key",recoveryKey.toString());
        input.setContent(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return input;
    }

    private MockHttpServletRequest directory() {
        var input = query();
        input.addParameter("requestVersion", "2");
        return input;
    }

    private void rejectDirectory(int status, MockHttpServletRequest input) {
        assertEquals(status, assertThrows(CustomerProfileHttp.HttpProblem.class, () ->
                http.candidates(site, row.request().id().toString(), input)).status);
        assertFalse(active);
    }

    @Test void candidatesBindTheExactRequestAndOnlyExposeIdAndDisplayName() {
        var response = http.candidates(site, row.request().id().toString(), directory());
        assertEquals(new Candidates(station,row.request(),null,25),requested);
        assertEquals("no-store",response.getHeaders().getCacheControl());
        assertEquals(List.of(target),response.getBody().items());
        assertFalse(response.getBody().toString().contains(target.displayName()));
        var fields = JsonMapper.builder().build().valueToTree(target).propertyNames();
        assertEquals(Set.of("id","displayName"), new HashSet<>(fields));
        assertEquals(1,lookups);
        ineligible = true;
        assertTrue(http.candidates(site, row.request().id().toString(), directory()).getBody().items().isEmpty());
        assertEquals(2,lookups);
    }

    @Test void replacementDirectoryRequiresBothPartsOfThePredecessor() {
        var previous = new Ref(randomUUID(), 2);
        var byId = directory();
        byId.addParameter("previousAssignmentId", previous.id().toString());
        rejectDirectory(400, byId);
        var byVersion = directory();
        byVersion.addParameter("previousAssignmentVersion", "2");
        rejectDirectory(400, byVersion);
        assertEquals(0, lookups);
        byId.addParameter("previousAssignmentVersion", "2");
        var response = http.candidates(site, row.request().id().toString(), byId);
        assertEquals(previous, requested.previous());
        assertEquals(List.of(target), response.getBody().items());
        byId.addParameter("previousAssignmentVersion", "3");
        rejectDirectory(400, byId);
        assertEquals(1, lookups);
    }

    @Test void recommendationIsOptInAndMustBeOnTheCompleteEligiblePage() {
        options = new Options(station, row.request(), List.of(target), null, target.id());
        var request = row.request().id().toString();
        var legacy = http.candidates(site, request, directory()).getBody();
        assertFalse(JsonMapper.builder().build().valueToTree(legacy).has("recommendedCourierId"));
        var optedIn = directory();
        optedIn.addHeader("Prefer", "pickup-recommendation");
        assertEquals(target.id(), http.candidates(site, request, optedIn).getBody().recommendedCourierId());
        options = new Options(station, row.request(), List.of(target), null, randomUUID());
        rejectDirectory(503, optedIn);
        options = new Options(station, row.request(), List.of(target), target.id(), target.id());
        optedIn.addParameter("limit", "1");
        rejectDirectory(503, optedIn);
    }

    @Test void directoryRejectsUnknownOrAmbiguousSelectionAndAdmissionChanges() {
        denied = true;
        rejectDirectory(401,query());
        denied = false;
        rejectDirectory(400,query());
        for (var key : List.of("requestVersion","courierId","actorId","stationVersion","limit","after")) {
            var input = directory();
            input.addParameter(key,"26");
            rejectDirectory(400,input);
        }
        assertNull(requested);
        revoked = true;
        rejectDirectory(403,directory());
        assertEquals(0,lookups);
        revoked = false;
        revokeDuringLookup = true;
        rejectDirectory(403,directory());
        assertEquals(1,lookups);
        revokeDuringLookup = false;
        revoked = false;
        noSource = true;
        rejectDirectory(503,directory());
        noSource = false;
        rollback = true;
        rejectDirectory(503,directory());
    }

    @Test void directoryRejectsWrongRequestDuplicateOrSelfAndInvalidContinuation() {
        for (var result : List.of(new Options(station, new Ref(randomUUID(),2), List.of(target), null),
                new Options(station,row.request(), List.of(target,target),null),
                new Options(station,row.request(), List.of(new Courier(issued.actor().accountId(),"Self")),null),
                new Options(station,row.request(), List.of(target),randomUUID()))) {
            options = result;
            rejectDirectory(503,directory());
        }
    }

    private MockHttpServletRequest query() {
        var request = new MockHttpServletRequest();
        request.addParameter("stationVersion","3");
        return request;
    }

    private void reject(int status, MockHttpServletRequest request) {
        assertEquals(status,assertThrows(CustomerProfileHttp.HttpProblem.class,()->http.list(site,request)).status);
        assertFalse(active);
    }

    @Test void scopedReadUsesExactCursorAndLocalDateWithoutDisclosingBooking() {
        var input = query();
        input.addParameter("date","2026-12-16");
        input.addParameter("limit","10");
        input.addParameter("afterRecordedAt",at.toString());
        input.addParameter("afterRequestId",after.requestId().toString());
        var response = http.list(site,input);
        assertFalse(active);
        assertEquals(new Query(station,LocalDate.of(2026,12,16),after,10),seen);
        assertEquals("no-store",response.getHeaders().getCacheControl());
        var body = response.getBody();
        assertEquals(station.id(),body.stationId());
        assertEquals(3,body.stationVersion());
        assertEquals(page.next().recordedAt().toString(),body.next().recordedAt());
        assertEquals(row.request().id(),body.next().requestId());
        var json = JsonMapper.builder().build().valueToTree(body.items().getFirst());
        assertEquals(Set.of("requestId","requestVersion","start","end","zone","parcelCount","locality","administrativeArea"),
                new HashSet<>(json.propertyNames()));
        assertEquals(row.area().locality(),json.get("locality").asString());
        assertEquals(row.area().administrativeArea(),json.get("administrativeArea").asString());
        assertFalse(body.toString().contains("Test locality"));
        assertFalse(page.toString().contains("Test province"));
        assertEquals(2,json.get("parcelCount").asInt());
        var exact = query();
        exact.addParameter("requestId",row.request().id().toString());
        exact.addParameter("date","2026-12-16");
        reject(503,exact); // A continuation is never valid for an exact match.
        page = new Page(station,List.of(row),null);
        assertEquals(1,http.list(site,exact).getBody().items().size());
        assertEquals(row.request().id(),seen.requestId());
        assertEquals(LocalDate.of(2026,12,16),seen.date());
        assertFalse(seen.toString().contains(row.request().id().toString()));
        var foreign = query();
        foreign.addParameter("requestId",randomUUID().toString());
        reject(503,foreign);
        page = new Page(station,List.of(),null);
        assertTrue(http.list(site,foreign).getBody().items().isEmpty());
    }

    @Test void closedQueryRejectsAmbiguityBeforeReadingAnyCandidate() {
        for (var id : List.of("", "not-a-uuid", "00000000-0000-0000-0000-000000000000")) {
            var invalid = query();
            invalid.addParameter("requestId", id);
            reject(400,invalid);
        }
        var duplicate = query();
        duplicate.addParameter("requestId",site,site);
        reject(400,duplicate);
        var ambiguous = query();
        ambiguous.addParameter("requestId",site);
        ambiguous.addParameter("afterRecordedAt",at.toString());
        ambiguous.addParameter("afterRequestId",after.requestId().toString());
        reject(400,ambiguous);
        reject(400,new MockHttpServletRequest());
        for (var key : List.of("stationVersion","actorId","courierId","afterRecordedAt","afterRequestId","address")) {
            var input = query();
            input.addParameter(key,"1");
            reject(400,input);
        }
        for (var value : List.of("0","26","-1","01")) {
            var input = query();
            input.addParameter("limit",value);
            reject(400,input);
        }
        var bad = query();
        bad.addParameter("date","2026-02-29");
        reject(400,bad);
        bad = query();
        bad.addParameter("afterRecordedAt","2026-12-16T10:01:02.123456789Z");
        bad.addParameter("afterRequestId",randomUUID().toString());
        reject(400,bad);
        bad = query();
        bad.addHeader("If-Match","1");
        reject(400,bad);
        bad = query();
        bad.setContent(new byte[]{1});
        reject(400,bad);
        assertNull(seen);
    }

    @Test void invalidSessionAndLostScopeDenyEvenAnEmptyPage() {
        page = new Page(station,List.of(),null);
        denied = true;
        reject(401,new MockHttpServletRequest());
        denied = false;
        revoked = true;
        reject(403,query());
        assertNull(seen);
        revoked = false;
        assertTrue(http.list(site,query()).getBody().items().isEmpty());
        assertEquals(25,seen.limit());
    }

    @Test void rollbackOrWrongStationCannotPublishResults() {
        rollback = true;
        reject(503,query());
        rollback = false;
        page = new Page(new Ref(randomUUID(),3),List.of(),null);
        reject(503,query());
        page = null;
        reject(503,query());
    }
}
