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
        for (String kind : List.of("pickup", "cod"))
            assertFalse(JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(new MockEnvironment(), kind));
        var env = accepted().withProperty("identity.cashier-roster.enabled", "false")
                .withProperty("shipping.pilot.business-cod-enabled", "true")
                .withProperty("shipping.pilot.pickup-assignment-enabled", "true");
        assertTrue(JdbcWorkforceSiteAssignments.cashierRuntimePermissions(env).isEmpty());
    }
    private static MockEnvironment collections() {
        return accepted().withProperty("identity.operations.enabled", "true")
                .withProperty("identity.courier-native.enabled", "true")
                .withProperty("identity.operations.environment", "TEST")
                .withProperty("identity.courier-native.environment", "TEST")
                .withProperty("identity.admin-dashboard.environment", "TEST");
    }
    @Test void acceptedTestCompositionEnablesOnlyApprovedRemittanceAndCashierPermissions() {
        var pickup = collections().withProperty("shipping.pilot.pickup-assignment-enabled", "true");
        assertTrue(JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(pickup, "pickup"));
        assertFalse(JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(pickup, "cod"));
        var cod = collections().withProperty("shipping.pilot.business-cod-enabled", "true");
        assertTrue(JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(cod, "cod"));
        assertFalse(JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(cod, "pickup"));
        assertEquals(Set.of("COD_REMITTANCE_READ", "COD_REMITTANCE_SUBMIT", "COD_CASHIER_READ",
                "COD_CASHIER_COUNT", "COD_CASHIER_CLOSE", "COD_CASHIER_ASSIGN"),
                JdbcWorkforceSiteAssignments.cashierRuntimePermissions(accepted()));
    }
    @Test void exceptionCatalogIsOptInAndPreservesCurrentFinancePermissions() {
        assertEquals(JdbcWorkforceSiteAssignments.cashierRuntimePermissions(accepted()),JdbcWorkforceSiteAssignments.runtimePermissions(accepted()));
        var allowed=JdbcWorkforceSiteAssignments.runtimePermissions(accepted().withProperty("identity.workforce-management.exceptions-enabled","true"));
        assertEquals(10,allowed.size());assertTrue(allowed.containsAll(JdbcWorkforceSiteAssignments.cashierRuntimePermissions(accepted())));
        assertTrue(allowed.containsAll(Set.of("DELIVERY_FAILURE_CONFIRM","DELIVERY_HANDBACK_CONFIRM","STATION_HANDBACK_READ","STATION_HANDBACK_CONFIRM")));
        assertThrows(IllegalStateException.class,()->JdbcWorkforceSiteAssignments.runtimePermissions(accepted().withProperty("identity.workforce-management.exceptions-enabled","TRUE")));
        assertThrows(IllegalStateException.class,()->JdbcWorkforceSiteAssignments.runtimePermissions(accepted().withProperty("identity.workforce-management.exceptions-enabled","true").withProperty("identity.cashier-roster.enabled","false")));
        var unsafe=accepted().withProperty("identity.workforce-management.exceptions-enabled","true");unsafe.addActiveProfile("production");
        assertThrows(IllegalStateException.class,()->JdbcWorkforceSiteAssignments.runtimePermissions(unsafe));
        assertFalse(allowed.contains("RETURN_HANDOVER_CONFIRM"));
        var returns=collections().withProperty("identity.workforce-management.exceptions-enabled","true")
                .withProperty("shipping.pilot.courier-failure-enabled","true")
                .withProperty("shipping.pilot.return-handover-enabled","true");
        var withReturn=JdbcWorkforceSiteAssignments.runtimePermissions(returns);
        assertEquals(11,withReturn.size());assertTrue(withReturn.containsAll(allowed));
        assertTrue(withReturn.contains("RETURN_HANDOVER_CONFIRM"));
        for(String key:List.of("identity.workforce-management.exceptions-enabled","shipping.pilot.courier-failure-enabled",
                "identity.operations.enabled","identity.operations.environment","identity.admin-dashboard.environment")) {
            String old=returns.getProperty(key);returns.withProperty(key,"false");
            assertThrows(IllegalStateException.class,()->JdbcWorkforceSiteAssignments.runtimePermissions(returns),key);
            returns.withProperty(key,old);
        }
        returns.withProperty("shipping.pilot.return-handover-enabled","TRUE");
        assertThrows(IllegalStateException.class,()->JdbcWorkforceSiteAssignments.runtimePermissions(returns));
        returns.withProperty("shipping.pilot.return-handover-enabled","true");
        returnHandoverBoundary(returns);
    }
    private static void returnHandoverBoundary(MockEnvironment returns) {
        var source=org.mockito.Mockito.mock(javax.sql.DataSource.class);
        var connection=org.mockito.Mockito.mock(java.sql.Connection.class);
        try {org.mockito.Mockito.when(connection.prepareStatement(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new java.sql.SQLException("Owned statement barrier","08006"));}
        catch(java.sql.SQLException impossible){throw new AssertionError(impossible);}
        var access=org.mockito.Mockito.mock(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Access.class);
        org.mockito.Mockito.when(access.purpose()).thenReturn("OPERATIONS");
        org.mockito.Mockito.when(access.environment()).thenReturn("TEST");
        var now=java.time.Instant.now();var site=java.util.UUID.randomUUID();
        var input=new com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.GrantInput(site,"RETURN_HANDOVER_CONFIRM",now,now.plusSeconds(30));
        var resource=new org.springframework.jdbc.datasource.ConnectionHolder(connection);
        org.springframework.transaction.support.TransactionSynchronizationManager.bindResource(source,resource);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var isolated=JdbcWorkforceSiteAssignments.forReturnHandover(source);
            var runtime=new JdbcWorkforceSiteAssignments(source,returns,
                    new org.springframework.beans.factory.support.StaticListableBeanFactory()
                        .getBeanProvider(com.elogistic.backend.dispatch.api.PickupStationReceiving.class));
            for(var issuer:java.util.List.of(new JdbcWorkforceSiteAssignments(source),JdbcWorkforceSiteAssignments.forHandback(source)))
                assertEquals(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.VALIDATION_FAILED,
                        assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->issuer.grant(access,input)).code());
            org.mockito.Mockito.when(access.purpose()).thenReturn("COURIER");
            assertEquals(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.VALIDATION_FAILED,
                    assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->isolated.grant(access,input)).code());
            org.mockito.Mockito.when(access.purpose()).thenReturn("OPERATIONS");
            org.mockito.Mockito.when(access.environment()).thenReturn("LOCAL");
            assertEquals(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.VALIDATION_FAILED,
                    assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->isolated.grant(access,input)).code());
            org.mockito.Mockito.when(access.environment()).thenReturn("TEST");
            var unbounded=new com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.GrantInput(site,"RETURN_HANDOVER_CONFIRM",now,java.time.Instant.MAX);
            assertEquals(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.VALIDATION_FAILED,
                    assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->isolated.grant(access,unbounded)).code());
            org.mockito.Mockito.verifyNoInteractions(connection);
            for(var issuer:List.of(isolated,runtime))
                assertEquals(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Code.SERVICE_UNAVAILABLE,
                        assertThrows(com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Failure.class,()->issuer.grant(access,input)).code());
            try {org.mockito.Mockito.verify(connection,org.mockito.Mockito.atLeastOnce()).prepareStatement(org.mockito.ArgumentMatchers.anyString());}
            catch(java.sql.SQLException impossible){throw new AssertionError(impossible);}
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.unbindResource(source);
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
    @Test void missingOrUnsafeIsolationIsRejected() {
        for (String kind : List.of("pickup", "cod")) {
            String flag = kind.equals("pickup") ? "shipping.pilot.pickup-assignment-enabled" : "shipping.pilot.business-cod-enabled";
            for (String key : List.of(flag,"identity.workforce-management.enabled","identity.operations.enabled",
                    "identity.courier-native.enabled","identity.operations.environment","identity.courier-native.environment",
                    "identity.admin-dashboard.environment","shipping.pilot.environment","customer.rollout")) {
                var bad = collections().withProperty(flag,"true").withProperty(key,"INVALID");
                assertThrows(IllegalStateException.class, () -> JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(bad,kind),key);
            }
            for (String profile : List.of("prod","production","PRODUCTION","demo","migration")) {
                var bad = collections().withProperty(flag,"true");bad.addActiveProfile(profile);
                assertThrows(IllegalStateException.class, () -> JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(bad,kind),profile);
            }
            for (String omitted : List.of("customer","identity","postgres","test")) {
                var bad = collections().withProperty(flag,"true");bad.setActiveProfiles(java.util.Arrays.stream(bad.getActiveProfiles()).filter(p -> !p.equals(omitted)).toArray(String[]::new));
                assertThrows(IllegalStateException.class, () -> JdbcWorkforceSiteAssignments.collectionRuntimeEnabled(bad,kind),omitted);
            }
        }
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
