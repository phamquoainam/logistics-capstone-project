package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.identity.internal.ProductionFinanceChargesComposition;
import com.elogistic.backend.identity.internal.infrastructure.*;
import java.time.Instant;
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

/** E1555. Call only from an isolated PostgreSQL fixture with an active synthetic FINANCE account
 * before granting charges visibility. No settlement controller, record or payout. */
public final class SettlementBrowserProofChecks {
    private static final String ORIGIN = "https://127.0.0.1";
    private static final String AUTH = "/api/v1/finance-auth/";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final FilterChain STOP = (q, r) -> fail("Unexpected controller access");
    private final Map<String,String> cookies = new HashMap<>();

    private final AtomicBoolean prepare = new AtomicBoolean(), approve = new AtomicBoolean();
    private final ProductionFinanceChargesComposition.Services services;
    private final DataSource source;
    private String access;

    private SettlementBrowserProofChecks(DataSource source, InvitationProtection protection) throws Exception {
        this.source = source;
        byte[] secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        java.util.function.BooleanSupplier off = () -> false;
        services = ProductionFinanceChargesComposition.create(source, RemittanceIssuerFixture.tokens("FINANCE"),
                protection, new JdbcIdentityRateLimiter(source, secret), mock(SmtpCustomerDelivery.class),
                ORIGIN, "TEST", Clock.systemUTC(), () -> true, off, off, off, off, off, () -> true,
                off, off, off, off, off, prepare::get, approve::get, off, off, off, off);
    }

    public static void verify(DataSource source, InvitationProtection protection, UUID actor,
                              String email, String password) throws Exception {
        var client = new SettlementBrowserProofChecks(source, protection);
        var realm = new org.springframework.jdbc.core.JdbcTemplate(source)
                .queryForObject("SELECT identity.workforce_realm('TEST')", UUID.class);
        try {
            client.signIn("login", JSON.writeValueAsBytes(Map.of("email", email, "password", password)), actor);
            client.verifyJoined(actor, realm, UUID.randomUUID());
        } finally {
            if (client.access != null) client.exchange(client.post(AUTH + "logout"), STOP, 204);
        }
    }

    private void verifyJoined(UUID actor, UUID realm, UUID org) throws Exception {
        var known=Map.of(actor, UUID.randomUUID());
        java.util.function.Supplier<IsolatedReconciliationIssuer> fresh=()->new IsolatedReconciliationIssuer(source,known);
        var config=new RemittanceIssuerFixture.FinanceBrowserConfiguration();
        for (var action: List.of(CodSettlementAccess.Action.PREPARE,CodSettlementAccess.Action.APPROVE)) {
            boolean preparing=action==CodSettlementAccess.Action.PREPARE;
            var issuer=fresh.get();
            var ports=RemittanceIssuerFixture.browserAdmissions(services,fresh.get(),fresh.get(),
                    preparing?issuer:fresh.get(), preparing?fresh.get():issuer, fresh.get());
            var from=Instant.now().minusSeconds(1);
            var id=UUID.randomUUID();
            issuer.planSettlement(realm,org,actor,id,2,action,from,from.plusSeconds(120),
                Set.of(IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_READ,preparing
                   ? IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_PREPARE
                   : IsolatedReconciliationIssuer.SettlementPermission.COD_SETTLEMENT_APPROVE));
            var first=UUID.randomUUID();
            for(String mode:List.of("disabled","csrf","origin","foreign","valid","conflict","replay","revoked")){
                prepare.set(preparing&&!mode.equals("disabled")); approve.set(!preparing&&!mode.equals("disabled"));
                UUID organization=mode.equals("foreign")?UUID.randomUUID():org;
                String path="/api/v1/finance-operations/organizations/"+organization+"/settlements/"+(preparing?"prepare":"approve");
                var http=post(path);
                http.addHeader("Authorization","Bearer "+access);
                var key=Set.of("valid","replay","revoked").contains(mode)?first:UUID.randomUUID();
                http.addHeader("Idempotency-Key",key.toString());
                if(mode.equals("csrf")) http.removeHeader("X-CSRF-Token");
                if(mode.equals("origin")){http.removeHeader("Origin");http.addHeader("Origin","https://invalid.example");}
                if(mode.equals("revoked")) issuer.revokeSettlement(id,2);
                var op=new CodSettlementAccess.Operation(organization,action,key);
                var seen=new AtomicBoolean();
                var committed=new AtomicBoolean();
                boolean passed=mode.equals("valid")||mode.equals("replay");
                exchange(http,(q,r)->{
                    var req=services.requests().current();
                    java.util.function.Function<CodSettlementAccess,Boolean> work=p->{
                        assertEquals(new CodSettlementAccess.Assignment(actor,id,2,op),
                                p.requireCurrent(TransactionSynchronizationManager.getResource(source),op));
                        seen.set(true);
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                            public void afterCompletion(int status){committed.set(status==STATUS_COMMITTED);}
                        });
                        return true;
                    };
                    if(preparing) config.eSettlementPrepare(ports).prepare(req,op,work);
                    else config.eSettlementApprove(ports).approve(req,op,work);
                },passed?200:mode.equals("origin")?401:403);
                assertEquals(passed,seen.get(),mode);assertEquals(passed,committed.get(),mode);
            }
        }
    }

    private void signIn(String endpoint, byte[] body, UUID actor) throws Exception {
        var request = post(AUTH + endpoint);
        if (body != null) request.setContent(body);
        var result = JSON.readTree(exchange(request, STOP, 200).getContentAsByteArray());
        access = result.get("accessToken").asString();
        assertEquals(actor.toString(), result.get("accountId").asString());
        for (var path : List.of(AUTH + "me", "/api/v1/finance-operations/charges")) {
            var get = request("GET", path);
            get.addHeader("Authorization", "Bearer " + access);
            exchange(get, STOP, 403);
        }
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
