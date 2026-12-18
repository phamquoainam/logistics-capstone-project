package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.*;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions;
import com.elogistic.backend.finance.api.CourierRemittanceSelections;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.Choice;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.OpenShift;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.Page;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions.Amount;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class CourierRemittanceReceiptHttpTests {
    private final UUID actor = UUID.randomUUID(), site = UUID.randomUUID(), key = UUID.randomUUID(),
            shift = UUID.randomUUID(), desk = UUID.randomUUID(), item = UUID.randomUUID(),
            request = UUID.randomUUID(), receipt = UUID.randomUUID();
    private final String path = "/api/v1/courier/sites/" + site + "/remittances/receipt";
    private final String row = """
            {"collectionId":"%s","assignmentVersion":9,"dueVnd":50000,"declaredVnd":50000}""".formatted(item);
    private final String body = """
            {"shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1,
             "items":[%s]}""".formatted(shift, desk, row);
    private final Instant now = Instant.parse("2026-12-17T00:00:00.123456Z");
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
            .withProperty("customer.rollout", "SANDBOX").withProperty("identity.courier-native.enabled", "true")
            .withProperty("identity.courier-native.environment", "TEST");
    private final Object resource = new Object();
    private final StaffRequestContext requests = () -> new StaffRequestContext.Request(UUID.randomUUID(), "private");
    private final Set<String> required = new HashSet<>();
    private UUID current = actor;
    private String denied;
    private boolean expired, late;
    private Long counted;
    private int lookups;
    private final CourierAdmission sessions = new CourierAdmission() {
        public <T> T execute(String encoded, UUID id, Function<Context,T> work) {
            assertEquals("private", encoded);
            if (expired) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            T value = work.apply(new Context(id, UUID.randomUUID(), new Subject(current, "private", 1)));
            if (late) throw new SecurityException(body);
            return value;
        }
        public void requireCurrent(Context context, Object held) {
            assertSame(resource, held);
            assertEquals(current, context.actor().accountId());
        }
    };
    private final RemittanceStations stations = new RemittanceStations() {
        public <T> T withStation(Actor who, UUID station, Action action, Function<Proof,T> work) {
            assertEquals(expectedAction, action);
            who.requireCurrent(resource);
            if (!site.equals(station)) throw new CourierSites.ScopeChanged();
            return work.apply((held, operation, account, target, permission) -> {
                assertEquals(current, account);
                assertSame(resource, held);
                assertEquals(site, target);
                assertEquals(action, operation);
                required.add(permission);
                if (permission.equals(denied)) throw new SecurityException(key.toString());
            });
        }
    };
    private final RemittanceWorkflow workflow = new RemittanceWorkflow(sessions, mock(CashierAdmission.class), stations);
    private final CourierRemittanceHistory history = (access, courier, station, original, source) -> {
        RemittanceAccess.Action.COURIER_HISTORY.requireScope(resource, access, courier, station);
        lookups++;
        if (!actor.equals(courier) || !key.equals(original)) throw new IllegalStateException(body);
        if (!shift.equals(source.shift().id()) || source.shift().version() != 2
                || !desk.equals(source.shiftAssignment().id()) || source.shiftAssignment().version() != 1
                || !source.items().equals(List.of(new Item(item, 9, 50000, 50000))))
            throw new IllegalArgumentException(key.toString());
        var count = counted == null ? Optional.<Allocation>empty() : Optional.of(new Allocation(
                receipt, now.plusSeconds(1), counted, Math.min(counted, 50000), Math.max(50000-counted, 0),
                Math.max(counted-50000, 0), counted != 50000));
        return new Receipt(request, now, List.of(new ReceiptLine(item, 50000, count)));
    };

    private MockMvc mvc() {
        return standaloneSetup(new CourierRemittanceReceiptHttp(requests, workflow, history, env)).build();
    }

    private String send(MockMvc mvc, String url, String input, int status, String... keys) throws Exception {
        var call = post(url).secure(true).contentType("application/json").content(input);
        for (var value : keys) call.header("Idempotency-Key", value);
        var result = mvc.perform(call).andReturn().getResponse();
        assertEquals(status, result.getStatus());
        assertEquals("no-store", result.getHeader("Cache-Control"));
        var value = result.getContentAsString();
        if (status != 200 || !url.equals(root + "/review") && !url.equals(root + "/selection")) {
            assertFalse(value.contains(shift.toString()));
            assertFalse(value.contains(desk.toString()));
        }
        for (var secret : List.of(key.toString(), "private", actor.toString()))
            assertFalse(value.contains(secret));
        return value;
    }

    @Test void originalRequestRecoversOnlyOwnedPendingAndCountedFields() throws Exception {
        var mvc = mvc();
        var json = JsonMapper.builder().build();
        for (Long amount : Arrays.asList(null, 50000L, 49000L, 51000L, 9_007_199_254_740_991L)) {
            counted = amount;
            var value = send(mvc, path, body, 200, key.toString());
            assertEquals(value, send(mvc, path, body, 200, key.toString()));
            var data = json.readTree(value);
            assertEquals(Set.of("requestId","submittedAt","lines"), data.propertyNames());
            assertEquals(request.toString(), data.get("requestId").asString());
            assertEquals(now.toString(), data.get("submittedAt").asString());
            assertEquals(1, data.get("lines").size());
            var line = data.get("lines").get(0);
            assertEquals(Set.of("collectionId","declaredVnd","count"), line.propertyNames());
            assertEquals(item.toString(), line.get("collectionId").asString());
            assertEquals(50000, line.get("declaredVnd").longValue());
            var count = line.get("count");
            if (amount == null) { assertTrue(count.isNull()); continue; }
            assertEquals(Set.of("receiptId","countedAt","countedVnd","acceptedVnd","outstandingVnd",
                    "excessVnd","discrepancy"), count.propertyNames());
            assertEquals(receipt.toString(), count.get("receiptId").asString());
            assertEquals(now.plusSeconds(1).toString(), count.get("countedAt").asString());
            assertEquals(amount.longValue(), count.get("countedVnd").longValue());
            assertEquals(Math.min(amount, 50000), count.get("acceptedVnd").longValue());
            assertEquals(Math.max(50000-amount, 0), count.get("outstandingVnd").longValue());
            assertEquals(Math.max(amount-50000, 0), count.get("excessVnd").longValue());
            assertEquals(amount != 50000, count.get("discrepancy").booleanValue());
        }
        assertEquals(Set.of("SITE_READ","COD_REMITTANCE_READ"), required);
        // V96 amounts are bigint. Never publish a count that Native cannot represent exactly.
        for (long unsafe : List.of(9_007_199_254_740_992L, 9_007_199_254_740_993L, Long.MAX_VALUE)) {
            counted = unsafe;
            assertEquals("{\"code\":\"SOURCE_UNAVAILABLE\"}", send(mvc, path, body, 503, key.toString()));
        }
    }

    @Test void foreignOrMismatchedOriginalNeverDisclosesExistence() throws Exception {
        var mvc = mvc();
        var opaque = send(mvc, path, body, 503, UUID.randomUUID().toString());
        assertEquals("{\"code\":\"SOURCE_UNAVAILABLE\"}", opaque);
        assertEquals(opaque, send(mvc, path, body.replace("50000","0").replace("\"dueVnd\":0","\"dueVnd\":50000"), 503, key.toString()));
        assertEquals(opaque, send(mvc, path, body.replace(desk.toString(), UUID.randomUUID().toString()), 503, key.toString()));
        for (var lines : List.of(List.<ReceiptLine>of(),
                List.of(new ReceiptLine(UUID.randomUUID(), 50000, Optional.empty())),
                List.of(new ReceiptLine(item, 50000, Optional.empty()), new ReceiptLine(item, 50000, Optional.empty())),
                List.of(new ReceiptLine(item, 49999, Optional.empty())))) {
            CourierRemittanceHistory inconsistent = (access, owner, station, command, data) ->
                    new Receipt(request, now, lines);
            var wrong = standaloneSetup(new CourierRemittanceReceiptHttp(requests, workflow, inconsistent, env)).build();
            assertEquals(opaque, send(wrong, path, body, 503, key.toString()));
        }
        current = UUID.randomUUID();
        assertEquals(opaque, send(mvc, path, body, 503, key.toString()));
    }

    @Test void stationGrantsSessionAndLateRevocationProtectEveryResponse() throws Exception {
        var mvc = mvc();
        var k = key.toString();
        send(mvc, path.replace(site.toString(), UUID.randomUUID().toString()), body, 403, k);
        for (String flag : List.of("SITE_READ","COD_REMITTANCE_READ")) {
            denied = flag;
            send(mvc, path, body, 403, k);
        }
        denied = null;
        expired = true;
        send(mvc, path, body, 401, k);
        assertEquals(0, lookups);
        expired = false;
        late = true;
        assertEquals("{\"code\":\"AUTHORITY_REQUIRED\"}", send(mvc, path, body, 403, k));
        assertEquals(1, lookups);
    }

    @Test void rejectsQueryDuplicateKeysAndUntrustedFieldsBeforeLookup() throws Exception {
        var mvc = mvc();
        var k = key.toString();
        send(mvc, path, body, 400);
        send(mvc, path, body, 400, k, k);
        send(mvc, path+"?station=other", body, 400, k);
        for (String invalid : List.of(body+body, body.replace(row,""), body.replace(row,row+","+row),
                body.replace("50000","-1"), body.replace("50000","0.01"), body.replace("50000","9223372036854775808"),
                body.replace(row,"null"), body.replace(row,"{\"actor\":1,"+row.substring(1)),
                "{\"shiftVersion\":2,"+body.substring(1), "{\"courierId\":1,"+body.substring(1)))
            send(mvc, path, invalid, 400, k);
        assertEquals(0, lookups);
    }

    private RemittanceStations.Action expectedAction = RemittanceStations.Action.COURIER_HISTORY;
    private final String root = path.substring(0, path.lastIndexOf('/'));
    private final String preview = body.replace("\"items\":[" + row + "]", "\"collectionIds\":[\"" + item + "\"]");
    private List<Amount> reviewed = List.of(new Amount(item, 9, 50000));
    private int calls;
    private final CourierRemittanceSubmissions port = new CourierRemittanceSubmissions() {
        public List<Amount> review(RemittanceAccess access, UUID who, UUID target, Reference actual,
                                   Reference assigned, List<UUID> ids) {
            RemittanceAccess.Action.SUBMIT.requireScope(resource, access, who, target);
            calls++;
            if (!actor.equals(who) || !actual.equals(new Reference(shift, 2))
                    || !assigned.equals(new Reference(desk, 1)) || !ids.equals(List.of(item)))
                throw new IllegalStateException(body);
            return reviewed;
        }

        public UUID submit(RemittanceAccess access, UUID who, UUID target, UUID k, Original original) {
            RemittanceAccess.Action.SUBMIT.requireScope(resource, access, who, target);
            calls++;
            if (!actor.equals(who) || !key.equals(k) || !original.equals(new Original(new Reference(shift, 2),
                    new Reference(desk, 1), List.of(new Item(item, 9, 50000, 50000)))))
                throw new IllegalStateException(body);
            return request;
        }
    };

    private MockMvc commands() {
        expectedAction = RemittanceStations.Action.SUBMIT;
        return standaloneSetup(new CourierRemittanceSubmissionHttp(requests, workflow, port, env)).build();
    }

    @Test void reviewsExactSelectionAndSubmitsOriginalOnlyAfterCommit() throws Exception {
        var mvc = commands();
        var json = JsonMapper.builder().build();
        var result = json.readTree(send(mvc, root + "/review", preview, 200));
        assertEquals(json.readTree(body.replace(",\"declaredVnd\":50000", "")
                .replace("\"items\"", "\"cashierOpened\":true,\"submitAuthorized\":true,\"items\"")), result);
        assertEquals(Set.of("SITE_READ", "COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT"), required);
        required.clear();
        var first = send(mvc, root, body, 200, key.toString());
        assertEquals("{\"requestId\":\"" + request + "\"}", first);
        assertEquals(first, send(mvc, root, body, 200, key.toString()));
        assertEquals(Set.of("SITE_READ", "COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT"), required);
        assertEquals(0, lookups);
        assertEquals(3, calls);
        late = true;
        send(mvc, root, body, 403, key.toString());
        send(mvc, root + "/review", preview, 403);
    }

    @Test void rejectsAmbiguousCommandsAndUntrustedApprovalBeforeFinance() throws Exception {
        var mvc = commands();
        var k = key.toString();
        var review = root + "/review";
        send(mvc, root, body, 400);
        send(mvc, root, body, 400, k, k);
        send(mvc, root + "?actor=x", body, 400, k);
        send(mvc, review + "?actor=x", preview, 400);
        send(mvc, review, preview, 400, k);
        send(mvc, review, body, 400);
        send(mvc, root, preview, 400, k);
        for (var bad : List.of(preview + preview, preview.replace("\"" + item + "\"", ""),
                preview.replace(item.toString(), item + "\",\"" + item), preview.replace(item.toString(), "123"),
                preview.replace(":2,", ":0,"), preview.replace("[\"", "[null,\""),
                "{\"cashierOpened\":true," + preview.substring(1)))
            send(mvc, review, bad, 400);
        for (var bad : List.of(body + body, body.replace(row, row + "," + row), body.replace("50000","-1"),
                body.replace("50000","9007199254740992"), "{\"submitAuthorized\":true," + body.substring(1)))
            send(mvc, root, bad, 400, k);
        assertEquals(0, calls);
    }

    @Test void submitAdmissionProtectsPreviewAndReplayEvenWithOriginalKey() throws Exception {
        var mvc = commands();
        var k = key.toString();
        for (var permission : List.of("SITE_READ", "COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT")) {
            denied = permission;
            send(mvc, root, body, 403, k);
            send(mvc, root + "/review", preview, 403);
        }
        denied = null;
        var foreign = root.replace(site.toString(), UUID.randomUUID().toString());
        send(mvc, foreign, body, 403, k);
        send(mvc, foreign + "/review", preview, 403);
        expired = true;
        send(mvc, root, body, 401, k);
        send(mvc, root + "/review", preview, 401);
        assertEquals(0, calls);
        expired = false;
        var opaque = send(mvc, root, body.replace("50000","49000"), 503, k);
        assertEquals(opaque, send(mvc, root + "/review", preview.replace(":2,", ":3,"), 503));
        current = UUID.randomUUID();
        assertEquals(opaque, send(mvc, root, body, 503, k));
        assertEquals(opaque, send(mvc, root + "/review", preview, 503));
    }

    @Test void incompleteForeignOrUnsafePreviewIsNeverDisclosed() throws Exception {
        var mvc = commands();
        var valid = reviewed.getFirst();
        for (var rows : List.of(List.<Amount>of(), List.of(valid, valid), List.of(new Amount(UUID.randomUUID(),9,50000)),
                List.of(new Amount(item,0,50000)), List.of(new Amount(item,9,0)),
                List.of(new Amount(item,9,Long.MAX_VALUE)), List.of(new Amount(item,Long.MAX_VALUE,50000)))) {
            reviewed = rows;
            assertEquals("{\"code\":\"SOURCE_UNAVAILABLE\"}", send(mvc, root + "/review", preview, 503));
        }
    }

    @Test void submissionRequiresBothFlagsAndIsolatedNativeProfile() {
        for (String mode : List.of("off","history","submit","both","prod","local")) {
            try (var ctx = new AnnotationConfigApplicationContext()) {
                env.setActiveProfiles("customer","identity","postgres", mode.equals("local") ? "local" : "test");
                if (mode.equals("prod")) env.addActiveProfile("prod");
                env.withProperty("shipping.pilot.courier-remittance-history-enabled",
                        String.valueOf(!Set.of("off","submit").contains(mode)));
                env.withProperty("shipping.pilot.courier-remittance-submission-enabled",
                        String.valueOf(!Set.of("off","history").contains(mode)));
                ctx.setEnvironment(env);
                ctx.registerBean("courierRequests", StaffRequestContext.class, () -> requests);
                ctx.registerBean(RemittanceWorkflow.class, () -> workflow);
                ctx.registerBean(CourierRemittanceSubmissions.class, () -> port);
                ctx.register(CourierRemittanceSubmissionHttp.class);
                ctx.refresh();
                assertEquals(mode.equals("both") ? 1 : 0, ctx.getBeansOfType(CourierRemittanceSubmissionHttp.class).size());
            }
        }
        env.withProperty("identity.courier-native.environment", "LOCAL");
        assertThrows(IllegalStateException.class, this::commands);
    }

    private final String selectPath = root + "/selection";
    private final String browse = "{\"shift\":null,\"after\":null}";
    private final String chosen = browse.replace("\"shift\":null",
            "\"shift\":" + body.substring(0, body.indexOf(",\n")) + "}");
    private final Choice choice = new Choice(new Reference(shift, 2), new Reference(desk, 1));
    private final OpenShift open = new OpenShift(choice, now, now.plusSeconds(600));

    private MockMvc picker(CourierRemittanceSelections source) {
        expectedAction = RemittanceStations.Action.SUBMIT;
        return standaloneSetup(new CourierRemittanceSelectionHttp(requests, workflow, source, env)).build();
    }

    @Test void selectionSeparatesShiftDiscoveryFromOwnedItemsAndPreservesCursor() throws Exception {
        var ids = java.util.stream.Stream.generate(UUID::randomUUID).limit(25).toList();
        var mvc = picker((access, who, target, selected, after) -> {
            RemittanceAccess.Action.SUBMIT.requireScope(resource, access, who, target);
            if (selected.isEmpty()) return new Page(List.of(open), List.of(), Optional.empty());
            assertEquals(choice, selected.get());
            if (after.isEmpty()) return new Page(List.of(open), ids, Optional.of(ids.getLast()));
            assertEquals(ids.getLast(), after.get());
            return new Page(List.of(open), List.of(item), Optional.empty());
        });
        var json = JsonMapper.builder().build();
        var list = json.readTree(send(mvc, selectPath, browse, 200));
        assertEquals(Set.of("shifts", "collectionIds", "next"), list.propertyNames());
        assertTrue(list.get("collectionIds").isEmpty() && list.get("next").isNull());
        var offered = list.get("shifts").get(0);
        assertEquals(Set.of("shiftId","shiftVersion","shiftAssignmentId","shiftAssignmentVersion","startsAt","endsAt"),
                offered.propertyNames());
        assertEquals(now.toString(), offered.get("startsAt").asString());
        assertEquals(now.plusSeconds(600).toString(), offered.get("endsAt").asString());
        assertEquals(shift.toString(), offered.get("shiftId").asString());
        assertEquals(desk.toString(), offered.get("shiftAssignmentId").asString());
        assertEquals(Set.of("SITE_READ","COD_REMITTANCE_READ","COD_REMITTANCE_SUBMIT"), required);
        var first = json.readTree(send(mvc, selectPath, chosen, 200));
        assertEquals(25, first.get("collectionIds").size());
        assertEquals(ids.getLast().toString(), first.get("next").asString());
        var more = chosen.replace("null", "\"" + ids.getLast() + "\"");
        var last = json.readTree(send(mvc, selectPath, more, 200));
        assertTrue(last.get("next").isNull());
        assertEquals(item.toString(), last.get("collectionIds").get(0).asString());
        denied = "COD_REMITTANCE_SUBMIT";
        send(mvc, selectPath, more, 403);
        denied = null;
        late = true;
        send(mvc, selectPath, chosen, 403);
    }

    @Test void selectionRejectsForgedFieldsInvalidCursorAndForeignPage() throws Exception {
        var mvc = picker((access, who, station, selected, after) -> {
            calls++;
            return new Page(List.of(), List.of(), Optional.empty());
        });
        send(mvc, selectPath + "?courierId=x", browse, 400);
        send(mvc, selectPath, browse, 400, key.toString());
        for (var bad : List.of("{}", browse+browse, body, chosen.replace(":2,", ":0,"),
                chosen.replace("\"shiftId\"", "\"cashierOpened\":true,\"shiftId\""),
                browse.replace("null}", "\"bad\"}"), "{\"courierId\":1," + browse.substring(1)))
            send(mvc, selectPath, bad, 400);
        assertEquals(0, calls);
        send(mvc, selectPath, browse, 200);
        send(mvc, selectPath, chosen, 503);
        for (var page : List.of(new Page(List.of(open), List.of(item), Optional.empty()),
                new Page(List.of(open,open), List.of(), Optional.empty()),
                new Page(List.of(open), List.of(), Optional.of(item))))
            send(picker((a,b,c,d,e) -> page), selectPath, browse, 503);
        send(picker((a,b,c,d,e) -> new Page(List.of(open), List.of(item,item), Optional.empty())),
                selectPath, chosen, 503);
        send(picker((a,b,c,d,e) -> new Page(List.of(open), List.of(item), Optional.empty())),
                selectPath, chosen.replace(":2,", ":3,"), 503);
    }

    @Test void selectionRequiresSeparateExplicitOptInInTestOnly() {
        for (int mask = 0; mask < 9; mask++) {
            try (var ctx = new AnnotationConfigApplicationContext()) {
                env.setActiveProfiles("customer", "identity", "postgres", "test");
                if (mask == 8) env.addActiveProfile("production");
                int flags = mask == 8 ? 7 : mask;
                env.withProperty("shipping.pilot.courier-remittance-history-enabled", String.valueOf((flags & 1) != 0));
                env.withProperty("shipping.pilot.courier-remittance-submission-enabled", String.valueOf((flags & 2) != 0));
                env.withProperty("shipping.pilot.courier-remittance-selection-enabled", String.valueOf((flags & 4) != 0));
                ctx.setEnvironment(env);
                ctx.registerBean("courierRequests", StaffRequestContext.class, () -> requests);
                ctx.registerBean(RemittanceWorkflow.class, () -> workflow);
                ctx.registerBean(CourierRemittanceSelections.class, () -> (a,b,c,d,e) -> fail());
                ctx.register(CourierRemittanceSelectionHttp.class);
                ctx.refresh();
                assertEquals(mask == 7 ? 1 : 0, ctx.getBeansOfType(CourierRemittanceSelectionHttp.class).size());
            }
        }
    }

    @Test void endpointRequiresIsolatedExplicitOptIn() {
        for (String mode : List.of("unset","false","true","production","without-test")) {
            try (var ctx = new AnnotationConfigApplicationContext()) {
                env.setActiveProfiles("customer","identity","postgres",mode.equals("without-test") ? "local" : "test");
                if (mode.equals("production")) env.addActiveProfile("prod");
                if (!mode.equals("unset")) env.withProperty("shipping.pilot.courier-remittance-history-enabled",
                        mode.equals("false") ? "false" : "true");
                ctx.setEnvironment(env);
                ctx.registerBean("courierRequests", StaffRequestContext.class, () -> requests);
                ctx.registerBean(RemittanceWorkflow.class, () -> workflow);
                ctx.registerBean(CourierRemittanceHistory.class, () -> history);
                ctx.register(CourierRemittanceReceiptHttp.class);
                ctx.refresh();
                assertEquals(mode.equals("true") ? 1 : 0, ctx.getBeansOfType(CourierRemittanceReceiptHttp.class).size());
            }
        }
        env.withProperty("shipping.pilot.environment", "PRODUCTION");
        assertThrows(IllegalStateException.class, this::mvc);
    }
    @Test void holderReceiptRequiresSubmitAndReturnsOnlyOwnStatement() throws Exception {
        expectedAction = RemittanceStations.Action.SUBMIT;
        var endpoint = root + "/holder";
        var payload = """
                {"shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1,
                 "requestId":"%s","collectionId":"%s","holder":"UNKNOWN"}""".formatted(shift,desk,request,item);
        var calls = new ArrayList<String>();
        var mobile = new RemittanceHolders() {
            public RemittanceHolders.Receipt declare(RemittanceAccess access, People pair, UUID owner, UUID station,
                                                     UUID original, Statement line) {
                calls.add("write");
                assertEquals(actor,owner);
                assertEquals(site,station);
                assertEquals(key,original);
                assertEquals(new Statement(new Reference(shift,2),new Reference(desk,1),request,item,Holder.UNKNOWN),line);
                RemittanceAccess.Action.SUBMIT.requireScope(resource,access,owner,station);
                return new RemittanceHolders.Receipt(receipt,Holder.UNKNOWN,now);
            }
            public RemittanceHolders.Receipt receipt(RemittanceAccess access, People pair, UUID owner, UUID station,
                                                     UUID original, Statement line) {
                calls.add("read");
                RemittanceAccess.Action.SUBMIT.requireScope(resource,access,owner,station);
                return new RemittanceHolders.Receipt(receipt,Holder.UNKNOWN,now);
            }
        };
        env.withProperty("identity.finance-charges.enabled","true")
                .withProperty("identity.finance-charges.environment","TEST")
                .withProperty("customer.security.origin","https://test.invalid");
        var mvc = standaloneSetup(new RemittanceHolderHttp(requests, mock(StaffRequestContext.class),
                workflow, (operation,site,key) -> { throw new AssertionError("Courier cannot enter Cashier"); },
                mobile, mock(RemittanceHolders.class), (action,account,station,access) -> {
                    assertEquals(RemittanceAccess.Action.SUBMIT,action);
                    return (r,s,c,k)->{};
                },env)).build();
        var value = send(mvc,endpoint,payload,200,key.toString());
        var result = JsonMapper.builder().build().readTree(value);
        assertEquals(Set.of("holder","recordedAt","receiptId"),result.propertyNames());
        assertEquals("UNKNOWN",result.get("holder").asString());
        assertEquals(receipt.toString(),result.get("receiptId").asString());
        assertEquals(now.toString(),result.get("recordedAt").asString());
        assertEquals(value,send(mvc,endpoint+"/receipt",payload,200,key.toString()));
        assertEquals(List.of("write","read"),calls);
        assertEquals(Set.of("SITE_READ","COD_REMITTANCE_READ","COD_REMITTANCE_SUBMIT"),required);
        send(mvc,endpoint,payload,400);
        send(mvc,endpoint+"?holder=x",payload,400,key.toString());
        send(mvc,endpoint,payload.replace("UNKNOWN","OTHER"),400,key.toString());
        send(mvc,endpoint,payload.replace("{","{\"actor\":null,"),400,key.toString());
        send(mvc,endpoint,payload.replace("{","{\"holder\":\"CASHIER\","),400,key.toString());
        assertEquals(2,calls.size());
        denied = "COD_REMITTANCE_SUBMIT";
        send(mvc,endpoint+"/receipt",payload,403,key.toString());
        denied = null;
        expired = true;
        send(mvc,endpoint,payload,401,key.toString());
        expired = false;
        late = true;
        send(mvc,endpoint,payload,403,key.toString());
    }

    @Test void holderRoutesStayOffWithoutDedicatedTestFlag() {
        try (var ctx = new AnnotationConfigApplicationContext()) {
            env.setActiveProfiles("customer","identity","postgres","test");
            ctx.setEnvironment(env);
            ctx.register(RemittanceHolderHttp.class);
            ctx.refresh();
            assertTrue(ctx.getBeansOfType(RemittanceHolderHttp.class).isEmpty());
        }
    }
}
