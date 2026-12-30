package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.finance.api.MerchantStatementReads;
import com.elogistic.backend.finance.internal.infrastructure.BatchStatementChecks;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.merchant.internal.BusinessWorkspaceConfiguration;
import com.elogistic.backend.orders.api.BusinessImports;
import com.elogistic.backend.orders.api.BusinessPreparations;
import com.elogistic.backend.orders.internal.BusinessPreparationConfiguration;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.BusinessPreparationHttp;
import com.elogistic.backend.workflow.internal.web.BusinessWorkspaceHttp;
import com.elogistic.backend.workflow.internal.web.MerchantStatementHttp;
import com.elogistic.backend.workflow.internal.web.OnboardingHttpErrors;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.net.ssl.SSLContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** A separate Customer cookie jar for the original Booking owner. No grants, enrollment or Finance credentials. */
final class BatchMerchantHttp implements BatchStatementChecks.CustomerPost, AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String AUTH = "/api/v1/customer-auth/";
    private final WorkforceHttpsRuntime.Client client;
    private final String base;
    private final Instant until;
    private String access;

    @TestConfiguration(proxyBeanMethods=false)
    @ConditionalOnProperty(name="finance.merchant-statements.enabled", havingValue="true")
    @Import({BusinessWorkspaceConfiguration.class, BusinessPreparationConfiguration.class, OnboardingHttpErrors.class,
            ContextRead.class})
    static class Host {
        // Keep the real Merchant admission internal. Do not expose preparation commands on the Finance host.
        @Bean MerchantStatementHttp merchantStatementHttp(CustomerAdmission customers, CustomerRequestContext requests,
                BusinessWorkspaces workspaces, BusinessPreparations drafts, BusinessImports imports,
                MerchantStatementReads statements, Environment env) {
            var admission = new BusinessPreparationHttp(customers, requests, workspaces, drafts, imports);
            return new MerchantStatementHttp(admission, statements, env.getRequiredProperty("identity.security.origin"),
                    env.getRequiredProperty("shipping.pilot.environment"), env.getRequiredProperty("customer.rollout"));
        }
    }

    // Expose only current memberships on the opt-in isolated browser host.
    @TestConfiguration(proxyBeanMethods=false)
    @org.springframework.web.bind.annotation.RestController
    @ConditionalOnProperty(name="test.bl501.merchant-web", havingValue="true")
    static class ContextRead {
        private final BusinessWorkspaceHttp workspace;
        ContextRead(CustomerAdmission customers, CustomerRequestContext requests, BusinessWorkspaces workspaces) {
            workspace = new BusinessWorkspaceHttp(customers, requests, workspaces, null);
        }
        @org.springframework.web.bind.annotation.GetMapping("/api/v1/customer/business-contexts")
        public org.springframework.http.ResponseEntity<BusinessWorkspaces.Contexts> contexts(
                jakarta.servlet.http.HttpServletRequest request) {
            return workspace.contexts(request);
        }
    }

    static void configure(Map<String,Object> settings) {
        if (!"TEST".equals(settings.get("shipping.pilot.environment")) || !"SANDBOX".equals(settings.get("customer.rollout"))
                || !"127.0.0.1".equals(settings.get("server.address"))) throw new SecurityException();
        settings.put("business.workspace.enabled", true);
        settings.put("business.workspace.environment", "TEST");
        settings.put("finance.merchant-statements.enabled", true);
        if (!settings.containsKey("merchant.customer-profile.receipt-keys")) {
            var key = Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password()));
            settings.put("merchant.customer-profile.receipt-keys", JSON.writeValueAsString(Map.of("m1",key)));
            settings.put("merchant.customer-profile.current-receipt-key", "m1");
        }
    }

    BatchMerchantHttp(UUID organization, String origin, SSLContext tls, Instant until) {
        if (!origin.matches("https://127[.]0[.]0[.]1:[0-9]{1,5}") || !Instant.now().isBefore(until))
            throw new SecurityException();
        this.until = until;
        this.base = "/api/v1/customer/organizations/" + organization + "/cod-statements/";
        this.client = new WorkforceHttpsRuntime.Client(origin, tls, true);
    }

    void login(UUID ownerId) throws Exception {
        if (access != null || !Instant.now().isBefore(until)) throw new SecurityException();
        var owner = S003CustomerBrowserRuntime.operationsCustomerControlCredentials();
        var challenge = csrf();
        if (!Instant.now().isBefore(until)) throw new SecurityException();
        var response = client.call("POST", AUTH + "login", Map.of("email",owner.login(),"password",owner.password()),
                null, true, challenge);
        assertEquals(200, response.statusCode(), "MERCHANT_LOGIN");
        var session = JSON.readTree(response.body());
        access = session.required("accessToken").stringValue();
        if (!ownerId.toString().equals(session.required("accountId").stringValue())) throw new SecurityException();
    }

    private Map<String,String> csrf() throws Exception {
        var response = client.call("GET", AUTH + "csrf", null, null, false, Map.of());
        assertEquals(200, response.statusCode(), "MERCHANT_CSRF");
        return Map.of("X-CSRF-Token", JSON.readTree(response.body()).required("challenge").stringValue());
    }

    @Override public JsonNode post(String path, Map<String,Object> body) throws Exception {
        return read(path, body, 200);
    }

    void verifyRevoked(LocalDate day, UUID settlementId, java.util.List<UUID> shipments) throws Exception {
        read(base + "list", Map.of("businessDate", day.toString()), 404);
        read(base + "detail", Map.of("settlementId", settlementId.toString()), 404);
        for (var shipment : shipments) read(base + "shipment", Map.of("shipment", shipment.toString()), 404);
    }

    private JsonNode read(String path, Map<String,Object> body, int expected) throws Exception {
        String field = Map.of(base + "list", "businessDate", base + "detail", "settlementId",
                base + "shipment", "shipment").get(path);
        if (access == null || field == null
                || !body.keySet().equals(Set.of(field)) || !Instant.now().isBefore(until)) throw new SecurityException();
        var challenge = csrf();
        if (!Instant.now().isBefore(until)) throw new SecurityException();
        var response = client.call("POST", path, body, access, true, challenge);
        assertEquals(expected, response.statusCode(), "MERCHANT_STATEMENT_" + field);
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        var result = JSON.readTree(response.body());
        if (expected == 404) {
            assertEquals("RESOURCE_NOT_FOUND", result.required("code").stringValue());
            assertEquals(Set.of("code","message","requestId"), result.propertyNames());
        }
        return result;
    }

    @Override public void close() throws Exception {
        try (client) {
            if (access != null || client.cookies.getCookieStore().getCookies().stream()
                    .anyMatch(c->c.getName().equals("__Host-elogistics.customer.refresh"))) {
                assertEquals(204, client.call("POST", AUTH + "logout", null, access, true, csrf()).statusCode());
                if (access != null) assertEquals(401, client.call("GET", AUTH + "me", null, access, false, Map.of()).statusCode());
            }
        } finally { access = null; }
    }
}
