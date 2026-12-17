package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.IdentitySessionCommands.AccessGrant;
import com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.Cookie;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST transport only. The owning fixture has already logged in and revokes all six grants on exit. */
public final class RemittanceIssuerFixture {
    private RemittanceIssuerFixture() {}
    private static final String ORIGIN = "https://127.0.0.1";

    public interface Session {
        DataSource source();
        UUID courier();
        UUID cashier();
        UUID station();
        <T> T execute(RemittanceAccess.Action operation, RemittanceWorkflow.Work<T> work) throws Exception;
    }

    @FunctionalInterface
    public interface Scenario {
        void run(Session session) throws Exception;
    }

    public static void verify(DataSource source, AccessGrant courier, AccessGrant cashier,
                              UUID station, Scenario scenario) throws Exception {
        var clock = Clock.systemUTC();
        var nativeTokens = tokens("COURIER");
        var financeTokens = tokens("FINANCE");
        var nativeToken = nativeTokens.issue(courier);
        var financeToken = financeTokens.issue(cashier);
        var browser = new JdbcIdentityBrowserState(source, IdentitySessionStorage.FINANCE);
        var staff = ProductionStaffRequestAdmission.finance(browser, ORIGIN);
        var challenge = browser.rebind(null, cashier.sessionId());
        var mobile = new ProductionCourierRequestAdmission(new IdentityRateLimiter() {
            public Reservation reserve(List<Subject> subjects) { throw new AssertionError("No refresh in fixture"); }
            public int cleanup() { throw new AssertionError("No cleanup via request admission"); }
        });
        var workflow = new RemittanceWorkflow(
                new JdbcCourierAdmission(source, verifier(nativeTokens), mobile, clock),
                JdbcFinanceChargesAdmission.cashier(source, verifier(financeTokens), staff::authorizeCashier, clock),
                JdbcStationReceivingScope.remittanceStations(source, () -> true));
        var owner = Thread.currentThread();
        class Bound implements Session {
            boolean active = true;
            public DataSource source() { return source; }
            public UUID courier() { return courier.accountId(); }
            public UUID cashier() { return cashier.accountId(); }
            public UUID station() { return station; }
            public <T> T execute(RemittanceAccess.Action action, RemittanceWorkflow.Work<T> work) throws Exception {
                if (Thread.currentThread() != owner || !active || TransactionSynchronizationManager.isActualTransactionActive())
                    throw new IllegalStateException("REMITTANCE_FIXTURE_SCOPE");
                var request = UUID.randomUUID();
                var http = new MockHttpServletRequest();
                http.setSecure(true);
                http.setMethod(switch (action) {
                    case CASHIER_HISTORY, COURIER_HISTORY -> "GET";
                    case SUBMIT, COUNT, CLOSE -> "POST";
                });
                RemittanceWorkflow.Work<T> checked = (actor, proof) -> {
                    action.requireScope(TransactionSynchronizationManager.getResource(source), proof, actor, station);
                    return work.apply(actor, proof);
                };
                if (action == RemittanceAccess.Action.COURIER_HISTORY || action == RemittanceAccess.Action.SUBMIT) {
                    http.addHeader("Authorization", "Bearer " + nativeToken);
                    try (var ignored = mobile.enter(request, http, nativeToken, courier.sessionId())) {
                        return workflow.courier(nativeToken, request, station, action, checked);
                    }
                }
                http.addHeader("Authorization", "Bearer " + financeToken);
                http.addHeader("Origin", ORIGIN);
                http.setCookies(new Cookie("__Host-argopost.finance.csrf", challenge.cookie()));
                http.addHeader("X-CSRF-Token", challenge.token());
                try (var ignored = staff.enter(request, financeToken, cashier.sessionId(), http)) {
                    return workflow.cashier(financeToken, request, station, action, checked);
                }
            }
        }
        var bound = new Bound();
        try { scenario.run(bound); }
        finally { bound.active = false; }
    }

    private static CustomerAccessVerifier verifier(ProductionAccessTokens tokens) {
        return encoded -> {
            var c = tokens.verify(encoded);
            return new CustomerAccessVerifier.Claim(c.sessionId(), c.accountId(), c.authVersion(), c.issuedAt(), c.expiresAt());
        };
    }

    private static ProductionAccessTokens tokens(String audience) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        var pair = generator.generateKeyPair();
        return new ProductionAccessTokens("isolated-fixture", audience, "test", (RSAPrivateKey) pair.getPrivate(),
                Map.of("test", (RSAPublicKey) pair.getPublic()), Clock.systemUTC());
    }
}
