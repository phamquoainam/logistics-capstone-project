package com.elogistic.backend.identity.internal;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionFinanceChargesConfigurationTests {
    @Test void financeRequiresExplicitIsolatedWorkforceAndSandboxHttps() {
        assertFalse(ProductionFinanceChargesConfiguration.enabled(new MockEnvironment()));
        var routeEnv = valid().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("shipping.pilot.remittance-holder-enabled", "true");
        var read = ProductionFinanceChargesConfiguration.testRoute(routeEnv, "finance.reconciliation.read.enabled");
        var payout = ProductionFinanceChargesConfiguration.testRoute(routeEnv, "finance.settlement.payout.enabled");
        assertFalse(read.getAsBoolean());
        routeEnv.withProperty("finance.reconciliation.read.enabled", "true");
        assertFalse(read.getAsBoolean());
        routeEnv.addActiveProfile("test");
        assertTrue(read.getAsBoolean());
        assertFalse(payout.getAsBoolean());
        routeEnv.withProperty("finance.reconciliation.read.enabled", "false");
        assertFalse(read.getAsBoolean());
        for (String invalid : new String[]{"false", "TRUE", "", "1"}) {
            routeEnv.withProperty("finance.settlement.payout.enabled", invalid);
            assertFalse(payout.getAsBoolean());
        }
        routeEnv.withProperty("finance.settlement.payout.enabled", "true");
        assertTrue(payout.getAsBoolean());
        routeEnv.withProperty("shipping.pilot.environment", "LOCAL");
        assertFalse(payout.getAsBoolean());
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
    @Test void cashierJournalRequiresIsolatedTestAndIndependentOptIn() {
        String flag = "shipping.pilot.cashier-journal-enabled";
        var env = valid().withProperty("shipping.pilot.environment", "TEST");
        assertFalse(ProductionFinanceChargesConfiguration.journalEnabled(env.withProperty(flag, "true")));
        env.addActiveProfile("test");
        assertTrue(ProductionFinanceChargesConfiguration.journalEnabled(env));
        for (var invalid : new String[]{"false", "", "TRUE"})
            assertFalse(ProductionFinanceChargesConfiguration.journalEnabled(env.withProperty(flag, invalid)));
        env.withProperty(flag, "true");
        assertFalse(ProductionFinanceChargesConfiguration.journalEnabled(
                env.withProperty("shipping.pilot.environment", "LOCAL")));
        env.withProperty("shipping.pilot.environment", "TEST");
        assertFalse(ProductionFinanceChargesConfiguration.journalEnabled(
                env.withProperty("identity.finance-charges.enabled", "false")));
        env.withProperty("identity.finance-charges.enabled", "true");
        env.addActiveProfile("prod");
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.journalEnabled(env));
    }

    @Test void cashierCountIsIndependentAndConfinedToTest() {
        var env = valid().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("shipping.pilot.cashier-journal-enabled", "true");
        env.addActiveProfile("test");
        var flag = "shipping.pilot.cashier-count-enabled";
        assertFalse(ProductionFinanceChargesConfiguration.countEnabled(env));
        env.withProperty("shipping.pilot.cashier-journal-enabled", "false");
        assertTrue(ProductionFinanceChargesConfiguration.countEnabled(env.withProperty(flag, "true")));
        assertFalse(ProductionFinanceChargesConfiguration.journalEnabled(env));
        for (var invalid : new String[]{"false", "", "TRUE"})
            assertFalse(ProductionFinanceChargesConfiguration.countEnabled(env.withProperty(flag, invalid)));
        env.withProperty(flag, "true");
        assertFalse(ProductionFinanceChargesConfiguration.countEnabled(env.withProperty("shipping.pilot.environment", "LOCAL")));
        env.withProperty("shipping.pilot.environment", "TEST");
        env.addActiveProfile("production");
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.countEnabled(env));
    }

    @Test void cashierOpeningNeedsSeparateExplicitTestOptIn() {
        var env = valid().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("shipping.pilot.cashier-count-enabled", "true")
                .withProperty("shipping.pilot.cashier-journal-enabled", "true");
        env.addActiveProfile("test");
        var flag = "shipping.pilot.cashier-opening-enabled";
        assertFalse(ProductionFinanceChargesConfiguration.openingEnabled(env));
        for (var invalid : new String[]{"false", "", "TRUE"})
            assertFalse(ProductionFinanceChargesConfiguration.openingEnabled(env.withProperty(flag, invalid)));
        assertTrue(ProductionFinanceChargesConfiguration.openingEnabled(env.withProperty(flag, "true")));
        assertFalse(ProductionFinanceChargesConfiguration.openingEnabled(env.withProperty("shipping.pilot.environment", "LOCAL")));
        env.withProperty("shipping.pilot.environment", "TEST");
        env.addActiveProfile("demo");
        assertThrows(IllegalStateException.class, () -> ProductionFinanceChargesConfiguration.openingEnabled(env));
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
