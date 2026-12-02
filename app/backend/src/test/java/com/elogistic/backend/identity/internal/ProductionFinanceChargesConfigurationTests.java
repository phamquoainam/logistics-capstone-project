package com.elogistic.backend.identity.internal;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionFinanceChargesConfigurationTests {
    @Test void financeRequiresExplicitIsolatedWorkforceAndSandboxHttps() {
        assertFalse(ProductionFinanceChargesConfiguration.enabled(new MockEnvironment()));
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(valid().withProperty("identity.finance-charges.enabled", "TRUE")));
        for (String flag : new String[]{"identity.workforce-management.enabled", "identity.admin-dashboard.enabled", "identity.staff.enabled", "identity.operations.enabled", "identity.courier-native.enabled", "server.ssl.enabled"})
            assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(valid().withProperty(flag, "false")));
        for (String profile : new String[]{"production", "prod", "demo", "migration", "PRODUCTION"}) {
            var env = valid(); env.setActiveProfiles("identity", "customer", "postgres", profile);
            assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(env));
        }
        for (String environment : new String[]{"DISABLED", "PRODUCTION", "LOCAL", "test"})
            assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(valid().withProperty("identity.finance-charges.environment", environment)));
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(valid().withProperty("server.forward-headers-strategy", "NATIVE")));
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.enabled(valid().withProperty("customer.rollout", "PUBLIC")));
        assertTrue(ProductionFinanceChargesConfiguration.enabled(valid()));
    }
    private MockEnvironment valid() {
        var env = new MockEnvironment().withProperty("identity.workforce-management.enabled", "true")
            .withProperty("identity.admin-dashboard.enabled", "true").withProperty("identity.admin-dashboard.environment", "TEST")
            .withProperty("server.ssl.enabled", "true").withProperty("customer.rollout", "SANDBOX");
        env.setActiveProfiles("identity", "customer", "postgres");
        for (String purpose : new String[]{"staff", "operations", "courier-native", "finance-charges"})
            env.withProperty("identity." + purpose + ".enabled", "true").withProperty("identity." + purpose + ".environment", "TEST");
        return env;
    }
}
