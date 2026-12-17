package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.*;
import com.elogistic.backend.finance.api.RemittanceAccess;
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
            assertEquals(Action.COURIER_HISTORY, action);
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
        for (var secret : List.of(key.toString(), "private", actor.toString(), shift.toString(), desk.toString()))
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
}
