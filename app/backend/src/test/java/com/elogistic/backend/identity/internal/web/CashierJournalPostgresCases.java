package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.Cookie;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Isolated servlet boundary + real PG admission. No controller, shift or Finance result is simulated. */
public final class CashierJournalPostgresCases {
    private static final String ORIGIN = "https://127.0.0.1";
    private static final String AUTH = "/api/v1/finance-auth/";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final FilterChain STOP = (q, r) -> fail("Unexpected controller access");
    private final Map<String,String> cookies = new HashMap<>();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final ProductionFinanceChargesComposition.Services services;
    private final RemittanceWorkflow workflow;
    private final DataSource source;
    private String access;

    private CashierJournalPostgresCases(DataSource source, InvitationProtection protection) throws Exception {
        this.source = source;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        services = ProductionFinanceChargesComposition.create(source, RemittanceIssuerFixture.tokens("FINANCE"),
                protection, new JdbcIdentityRateLimiter(source, secret), mock(SmtpCustomerDelivery.class),
                ORIGIN, "TEST", Clock.systemUTC(), () -> true, enabled::get);
        workflow = new RemittanceWorkflow(mock(CourierAdmission.class), services.journal(),
                JdbcStationReceivingScope.remittanceStations(source, enabled::get));
    }

    public static void verify(DataSource source, InvitationProtection protection, UUID station, UUID cashier,
                              String email, String password) throws Exception {
        var session = new CashierJournalPostgresCases(source, protection);
        session.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), cashier);
        try {
            session.read(station, cashier, false);
            session.signIn("refresh", null, cashier);
            session.read(station, cashier, false);
            session.read(station, cashier, true);
        } finally {
            session.enabled.set(true);
            session.exchange(session.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void signIn(String endpoint, byte[] body, UUID actor) throws Exception {
        var request = post(AUTH + endpoint);
        if (body != null) request.setContent(body);
        var result = JSON.readTree(exchange(request, STOP, 200).getContentAsByteArray());
        assertEquals(actor.toString(), result.get("accountId").asString());
        access = result.get("accessToken").asString();
        for (var path : List.of(AUTH + "me", "/api/v1/finance-operations/charges")) {
            var get = request("GET", path);
            get.addHeader("Authorization", "Bearer " + access);
            exchange(get, STOP, 403);
        }
    }

    private void read(UUID station, UUID cashier, boolean withdraw) throws Exception {
        String path = "/api/v1/finance-operations/sites/" + station + "/remittances/journal";
        var http = post(path);
        http.addHeader("Authorization", "Bearer " + access);
        http.setContent(JSON.writeValueAsBytes(Map.of("filter", "ALL", "limit", 20)));
        var entered = new AtomicBoolean();
        var committed = new AtomicBoolean();
        var rolledBack = new AtomicBoolean();
        exchange(http, (q, r) -> {
            var request = services.requests().current();
            for (var action : List.of(Action.COUNT, Action.CLOSE))
                assertThrows(SecurityException.class, () -> workflow.cashier(request.encodedAccess(),
                        request.requestId(), station, action, (a, p) -> fail("Journal cannot mutate")));
            assertThrows(SecurityException.class, () -> workflow.cashier(request.encodedAccess(),
                    request.requestId(), UUID.randomUUID(), Action.CASHIER_HISTORY, (a, p) -> fail("Wrong site")));
            workflow.cashier(request.encodedAccess(), request.requestId(), station, Action.CASHIER_HISTORY,
                    (actor, proof) -> {
                        assertEquals(cashier, actor);
                        Action.CASHIER_HISTORY.requireScope(TransactionSynchronizationManager.getResource(source),
                                proof, actor, station);
                        entered.set(true);
                        if (withdraw) TransactionSynchronizationManager.registerSynchronization(
                                new TransactionSynchronization() {
                                    @Override public int getOrder() { return Integer.MIN_VALUE; }
                                    @Override public void beforeCommit(boolean readOnly) { enabled.set(false); }
                                    @Override public void afterCompletion(int status) {
                                        rolledBack.set(status == STATUS_ROLLED_BACK);
                                    }
                                });
                        return null;
                    });
            committed.set(true);
        }, withdraw ? 403 : 200);
        assertTrue(entered.get());
        assertEquals(withdraw, rolledBack.get());
        assertEquals(!withdraw, committed.get());
        if (withdraw) exchange(http, STOP, 403);
    }

    private MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setSecure(true);
        request.addHeader("Origin", ORIGIN);
        request.setCookies(cookies.entrySet().stream().map(e -> new Cookie(e.getKey(), e.getValue()))
                .toArray(Cookie[]::new));
        return request;
    }

    private MockHttpServletRequest post(String path) throws Exception {
        var challenge = exchange(request("GET", AUTH + "csrf"), STOP, 200);
        var post = request("POST", path);
        post.setContentType("application/json");
        post.addHeader("X-CSRF-Token", JSON.readTree(challenge.getContentAsByteArray()).get("csrfToken").asString());
        return post;
    }

    private MockHttpServletResponse exchange(MockHttpServletRequest request, FilterChain chain, int expected)
            throws Exception {
        var response = new MockHttpServletResponse();
        services.guard().doFilter(request, response, chain);
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals(expected, response.getStatus(), request.getRequestURI());
        for (var header : response.getHeaders("Set-Cookie")) {
            var pair = header.split(";", 2)[0].split("=", 2);
            cookies.put(pair[0], pair[1]);
        }
        return response;
    }
}
