package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

/** Identity and Station fixtures only. Read back the live V96.1 shift using a read-only PG transaction. */
public final class CashierJournalPostgresCases {
    private final MockMvc mvc;
    private final UUID site, request, courier;
    private static final String ORIGIN = "https://test.invalid";

    public CashierJournalPostgresCases(DataSource source, CashierRemittanceReads reads, UUID cashier,
                                      UUID site, UUID request, UUID courier) {
        this.site = site;
        this.request = request;
        this.courier = courier;
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setReadOnly(true);
        var admission = new CashierAdmission() {
            public <T> T execute(String encoded, UUID id, Function<Session,T> work) {
                var session = UUID.randomUUID();
                return tx.execute(status -> work.apply(new Session() {
                    public UUID accountId() { return cashier; }
                    public UUID sessionId() { return session; }
                    public UUID requestId() { return id; }
                    public long securityVersion() { return 1; }
                    public void requireCurrent(Object resource) {
                        assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
                        assertSame(TransactionSynchronizationManager.getResource(source), resource);
                    }
                }));
            }
        };
        var stations = new RemittanceStations() {
            public <T> T withStation(Actor user, UUID station, Action action, Function<Proof,T> work) {
                assertEquals(Action.CASHIER_HISTORY, action);
                assertTrue(user.cashier());
                assertEquals(cashier, user.accountId());
                assertEquals(site, station);
                return work.apply((resource, operation, account, target, permission) -> {
                    user.requireCurrent(resource);
                    assertEquals(action, operation);
                    assertEquals(cashier, account);
                    assertEquals(site, target);
                    assertEquals("COD_CASHIER_READ", permission);
                });
            }
        };
        var env = new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX").withProperty("identity.finance-charges.enabled", "true")
                .withProperty("identity.finance-charges.environment", "TEST").withProperty("customer.security.origin", ORIGIN);
        var workflow = new RemittanceWorkflow(mock(CourierAdmission.class), admission, stations);
        mvc = standaloneSetup(new CashierJournalHttp(
                () -> new StaffRequestContext.Request(UUID.randomUUID(), "fixture"), workflow, reads, env)).build();
    }

    private JsonNode read(int status) throws Exception {
        var result = mvc.perform(post("/api/v1/finance-operations/sites/" + site + "/remittances/journal")
                .secure(true).contentType("application/json").header("Origin", ORIGIN)
                .header("Authorization","Bearer fixture").header("X-CSRF-Token","fixture")
                .content("""
                        {"desk":null,"filter":"ALL","after":null,"courier":null,"limit":25}"""))
                .andReturn().getResponse();
        assertEquals(status, result.getStatus());
        assertEquals("no-store", result.getHeader("Cache-Control"));
        return JsonMapper.builder().build().readTree(result.getContentAsString());
    }

    public void assertOpen(UUID receipt) throws Exception {
        var page = read(200);
        assertEquals(1, page.get("requests").size());
        var row = page.get("requests").get(0);
        assertEquals(request.toString(), row.get("requestId").asString());
        assertEquals(courier.toString(), row.get("courierId").asString());
        assertEquals(125000, row.get("dueVnd").longValue());
        assertEquals(receipt == null ? 125000 : 0, page.get("totals").get("pendingVnd").longValue());
        if (receipt == null) assertTrue(row.get("count").isNull());
        else assertEquals(receipt.toString(), row.get("count").get("receiptId").asString());
    }

    public void assertClosed() throws Exception {
        assertEquals(java.util.Set.of("code"), read(503).propertyNames());
    }
}
