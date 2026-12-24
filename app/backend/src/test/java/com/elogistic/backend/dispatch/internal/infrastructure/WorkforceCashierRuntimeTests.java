package com.elogistic.backend.dispatch.internal.infrastructure;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class WorkforceCashierRuntimeTests {
    private static MockEnvironment accepted() {
        var env = new MockEnvironment().withProperty("identity.cashier-roster.enabled", "true")
                .withProperty("identity.workforce-management.enabled", "true")
                .withProperty("identity.finance-charges.enabled", "true")
                .withProperty("identity.finance-charges.environment", "TEST")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        return env;
    }
    @Test void defaultAndUnrelatedFlagsDoNotEnableFinanceGrants() {
        assertTrue(JdbcWorkforceSiteAssignments.cashierRuntimePermissions(new MockEnvironment()).isEmpty());
        var env = accepted().withProperty("identity.cashier-roster.enabled", "false")
                .withProperty("shipping.pilot.business-cod-enabled", "true")
                .withProperty("shipping.pilot.pickup-assignment-enabled", "true");
        assertTrue(JdbcWorkforceSiteAssignments.cashierRuntimePermissions(env).isEmpty());
    }
    @Test void acceptedTestCompositionEnablesOnlyApprovedRemittanceAndCashierPermissions() {
        assertEquals(Set.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT", "COD_CASHIER_READ",
                "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE", "COD_CASHIER_ASSIGN"),
                JdbcWorkforceSiteAssignments.cashierRuntimePermissions(accepted()));
    }
    @Test void missingOrUnsafeIsolationIsRejected() {
        for (String key : List.of("identity.cashier-roster.enabled", "identity.workforce-management.enabled",
                "identity.finance-charges.enabled", "identity.finance-charges.environment",
                "shipping.pilot.environment", "customer.rollout")) {
            var invalid = accepted().withProperty(key, "INVALID");
            assertThrows(IllegalStateException.class,
                    () -> JdbcWorkforceSiteAssignments.cashierRuntimePermissions(invalid), key);
        }
        for (String profile : List.of("production", "prod", "demo", "migration", "PRODUCTION")) {
            var invalid = accepted();invalid.addActiveProfile(profile);
            assertThrows(IllegalStateException.class,
                    () -> JdbcWorkforceSiteAssignments.cashierRuntimePermissions(invalid), profile);
        }
        for (String omitted : List.of("customer", "identity", "postgres", "test")) {
            var invalid = accepted();invalid.setActiveProfiles(
                    List.of("customer", "identity", "postgres", "test").stream()
                    .filter(p -> !p.equals(omitted)).toArray(String[]::new));
            assertThrows(IllegalStateException.class,
                    () -> JdbcWorkforceSiteAssignments.cashierRuntimePermissions(invalid), omitted);
        }
    }
}
