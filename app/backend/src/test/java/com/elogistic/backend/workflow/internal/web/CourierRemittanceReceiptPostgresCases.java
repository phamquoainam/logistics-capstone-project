package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

/** V96 integration. Identity and Station are fixtures here. Finance runs in a real read-only transaction. */
public final class CourierRemittanceReceiptPostgresCases {
    private CourierRemittanceReceiptPostgresCases() {}

    public static void verify(TransactionTemplate tx, RemittanceAccess grants, CourierRemittanceHistory history,
            UUID actor, UUID station, UUID key, CourierRemittanceHistory.Original original,
            CourierRemittanceHistory.Receipt expected) {
        assertTrue(tx.isReadOnly());
        var admission = new CourierAdmission() {
            public <T> T execute(String encoded, UUID request, Function<Context, T> work) {
                return tx.execute(status -> work.apply(new Context(request, UUID.randomUUID(),
                        new Subject(actor, "fixture", 1))));
            }
        };
        var stations = new RemittanceStations() {
            public <T> T withStation(Actor user, UUID site, Action action, Function<Proof, T> work) {
                assertEquals(Action.COURIER_HISTORY, action);
                assertEquals(actor, user.accountId());
                assertEquals(station, site);
                return work.apply((resource, chosen, courier, target, permission) -> {
                    assertEquals(action, chosen);
                    grants.requireGrant(resource, RemittanceAccess.Audience.COURIER, courier, target,
                            RemittanceAccess.Permission.valueOf(permission));
                });
            }
        };
        var env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX").withProperty("identity.courier-native.enabled", "true")
                .withProperty("identity.courier-native.environment", "TEST");
        var flow = new RemittanceWorkflow(admission, mock(CashierAdmission.class), stations);
        var controller = new CourierRemittanceReceiptHttp(
                () -> new StaffRequestContext.Request(UUID.randomUUID(), "fixture"), flow, history, env);
        var mvc = standaloneSetup(controller).build();
        var json = JsonMapper.builder().build();
        var data = json.createObjectNode();
        data.put("shiftId", original.shift().id().toString());
        data.put("shiftVersion", original.shift().version());
        data.put("shiftAssignmentId", original.shiftAssignment().id().toString());
        data.put("shiftAssignmentVersion", original.shiftAssignment().version());
        data.set("items", json.valueToTree(original.items()));
        String path = "/api/v1/courier/sites/" + station + "/remittances/receipt";
        try {
            var result = mvc.perform(post(path).secure(true).contentType("application/json")
                    .header("Idempotency-Key", key.toString()).content(json.writeValueAsBytes(data)))
                    .andReturn().getResponse();
            assertEquals(200, result.getStatus());
            assertEquals("no-store", result.getHeader("Cache-Control"));
            var response = json.readTree(result.getContentAsByteArray());
            assertEquals(expected.requestId().toString(), response.get("requestId").asString());
            assertEquals(expected.submittedAt().toString(), response.get("submittedAt").asString());
            var lines = response.get("lines");
            assertEquals(original.items().size(), lines.size());
            var seen = new java.util.HashSet<String>();
            for (var line : lines) {
                assertTrue(seen.add(line.get("collectionId").asString()));
                var stored = expected.lines().stream().filter(l ->
                        l.collectionId().toString().equals(line.get("collectionId").asString())).findFirst().orElseThrow();
                assertEquals(stored.declaredVnd(), line.get("declaredVnd").longValue());
                var count = line.get("count");
                if (stored.count().isEmpty()) { assertTrue(count.isNull()); continue; }
                var allocation = stored.count().orElseThrow();
                assertEquals(allocation.receiptId().toString(), count.get("receiptId").asString());
                assertEquals(allocation.countedAt().toString(), count.get("countedAt").asString());
                assertEquals(allocation.countedVnd(), count.get("countedVnd").longValue());
                assertEquals(allocation.acceptedVnd(), count.get("acceptedVnd").longValue());
                assertEquals(allocation.outstandingVnd(), count.get("outstandingVnd").longValue());
                assertEquals(allocation.excessVnd(), count.get("excessVnd").longValue());
                assertEquals(allocation.discrepancy(), count.get("discrepancy").booleanValue());
            }
            data.put("shiftVersion", original.shift().version() + 1);
            var denied = mvc.perform(post(path).secure(true).contentType("application/json")
                    .header("Idempotency-Key", key.toString()).content(json.writeValueAsBytes(data)))
                    .andReturn().getResponse();
            assertEquals(503, denied.getStatus());
            assertEquals("{\"code\":\"SOURCE_UNAVAILABLE\"}", denied.getContentAsString());
        } catch (Exception failure) {
            throw new AssertionError("Receipt lookup failed", failure);
        }
    }
}
