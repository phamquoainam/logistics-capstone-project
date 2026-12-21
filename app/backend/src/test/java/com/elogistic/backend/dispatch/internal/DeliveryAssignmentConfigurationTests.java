package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryAssignmentConfigurationTests {
    private MockEnvironment policy(){return new MockEnvironment()
        .withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
        .withProperty("shipping.pilot.delivery-assignments-enabled","true")
        .withProperty("shipping.pilot.delivery-assignments-policy-reference","M4-DELIVERY-ASSIGNMENT-LOCAL-20261206")
        .withProperty("shipping.pilot.delivery-assignments-policy-version","1")
        .withProperty("shipping.pilot.current-delivery-facts-enabled","true")
        .withProperty("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206")
        .withProperty("shipping.pilot.current-delivery-facts-policy-version","1");}
    private static final String FLAG = "shipping.pilot.courier-failure-enabled";
    private static final String REATTEMPT = "shipping.pilot.dispatcher-reattempt-enabled";

    @Test void originalLookupAndReattemptRequireTheirOwnCurrentSwitch() {
        var source = mock(DataSource.class);
        var env = policy().withProperty(FLAG, "true").withProperty(REATTEMPT, "true");
        env.setActiveProfiles("customer", "identity", "postgres");
        try (var app = host(env, source)) {
            app.refresh();
            assertNotNull(app.getBean(DeliveryReattempts.class));
            var lookup = app.getBean(DeliveryReattempts.Originals.class);
            for (String flag : java.util.List.of(FLAG, REATTEMPT, "shipping.pilot.delivery-assignments-enabled")) {
                env.setProperty(flag, "false");
                var failure = assertThrows(DeliveryAssignments.Failure.class, () -> lookup.withOriginal(
                        mock(DeliveryAssignments.OpsAccess.class), java.util.UUID.randomUUID(),
                        java.util.UUID.randomUUID(), null, null, (view, mode) -> fail()));
                assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, failure.code());
                env.setProperty(flag, "true");
            }
        }
        verifyNoInteractions(source);
    }

    @Test void cannotStartReattemptWithFailureOffOrForbiddenProfile() {
        var source = mock(DataSource.class);
        for (String profile : java.util.List.of("test", "prod", "production", "migration", "demo")) {
            var env = policy().withProperty(REATTEMPT, "true");
            if (!profile.equals("test")) env.setProperty(FLAG, "true");
            env.setActiveProfiles("customer", "identity", "postgres", profile);
            try (var app = host(env, source)) {
                assertThrows(org.springframework.beans.BeansException.class, app::refresh);
            }
        }
        verifyNoInteractions(source);
    }

    private AnnotationConfigApplicationContext host(MockEnvironment env, DataSource source) {
        var host = new AnnotationConfigApplicationContext();
        host.setEnvironment(env);
        host.registerBean(DataSource.class, () -> source);
        host.register(DeliveryAssignmentConfiguration.class);
        return host;
    }

    @Test void courierFailureIsOffWithoutExplicitOptInAndPostgres() {
        var source = mock(DataSource.class);
        for (boolean postgres : new boolean[]{true, false}) {
            var env = policy();
            if (postgres) env.setActiveProfiles("customer", "identity", "postgres");
            else {
                env.setActiveProfiles("customer", "identity");
                env.setProperty(FLAG, "true");
            }
            try (var host = host(env, source)) {
                host.refresh();
                assertTrue(host.getBeansOfType(DeliveryFailureAccess.Reporting.class).isEmpty());
                assertTrue(host.getBeansOfType(DeliveryReattempts.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void courierReportingRequiresBothLivePoliciesWithoutPublishingDispatcherWrites() {
        var source = mock(DataSource.class);
        for (String scope : java.util.List.of("LOCAL", "TEST")) {
            var env = policy().withProperty(FLAG, "true").withProperty("shipping.pilot.environment", scope);
            env.setActiveProfiles("customer", "identity", "postgres");
            try (var host = host(env, source)) {
                host.refresh();
                var reporting = host.getBean(DeliveryFailureAccess.Reporting.class);
                assertNotNull(reporting.access());
                assertNotNull(reporting.selections());
                assertNotNull(reporting.recorded());
                assertFalse(DeliveryReattempts.class.isInstance(reporting.recorded()));
                assertTrue(host.getBeansOfType(DeliveryReattempts.class).isEmpty());
                assertEquals(1, host.getBeansOfType(DeliveryAssignments.class).size());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void liveCourierSwitchLossBlocksAllReportingPathsInABoundTransaction() throws Exception {
        var source = mock(DataSource.class);
        var env = policy().withProperty(FLAG, "true");
        env.setActiveProfiles("customer", "identity", "postgres");
        var connection = mock(java.sql.Connection.class);
        when(connection.getTransactionIsolation()).thenReturn(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        try (var host = host(env, source)) {
            host.refresh();
            var reporting = host.getBean(DeliveryFailureAccess.Reporting.class);
            for (int path = 0; path < 3; path++) {
                var holder = new org.springframework.jdbc.datasource.ConnectionHolder(connection);
                TransactionSynchronizationManager.initSynchronization();
                TransactionSynchronizationManager.setActualTransactionActive(true);
                TransactionSynchronizationManager.bindResource(source, holder);
                var actor = mock(DeliveryAssignments.CourierAccess.class);
                var site = java.util.UUID.randomUUID();
                try {
                    env.setProperty(FLAG, "false");
                    int operation = path;
                    var denied = assertThrows(DeliveryAssignments.Failure.class, () -> {
                        switch (operation) {
                            case 0 -> reporting.selections().withCurrent(actor, site, null, null, ignored -> fail());
                            case 1 -> reporting.access().require(actor, holder, site, null);
                            case 2 -> reporting.recorded().requireRecordedSuccessor(actor, holder, site, null, null, null, null);
                        }
                    });
                    assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE, denied.code());
                    assertTrue(holder.isRollbackOnly());
                    verifyNoInteractions(actor, source);
                } finally {
                    TransactionSynchronizationManager.unbindResource(source);
                    TransactionSynchronizationManager.clear();
                }
            }
        }
    }

    @Test void courierFailureCannotStartWithoutAssignmentsOrOnProduction() {
        var source = mock(DataSource.class);
        for (String key : java.util.List.of("shipping.pilot.delivery-assignments-enabled",
                "shipping.pilot.current-delivery-facts-enabled", "customer.rollout", "prod", "production")) {
            var env = policy().withProperty(FLAG, "true");
            env.setActiveProfiles("customer", "identity", "postgres");
            if (key.startsWith("prod")) env.addActiveProfile(key);
            else env.setProperty(key, "false");
            try (var host = host(env, source)) {
                assertThrows(org.springframework.beans.BeansException.class, host::refresh);
            }
        }
        verifyNoInteractions(source);
    }

    @Test void defaultOffCannotAcquireAConnectionOrAuthorizeARead(){
        var source=mock(DataSource.class);var bean=new DeliveryAssignmentConfiguration().deliveryAssignments(source,new MockEnvironment());
        var error=assertThrows(DeliveryAssignments.Failure.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,error.code());verifyNoInteractions(source);
        var candidates=new DeliveryAssignmentConfiguration().deliveryAssignmentCandidates(source,new MockEnvironment());
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,assertThrows(DeliveryAssignments.Failure.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25)).code());verifyNoInteractions(source);
    }
    @Test void requestedOnInvalidPolicyOrProductionProfileFailsAtRegistration(){
        var source=mock(DataSource.class);var config=new DeliveryAssignmentConfiguration();
        for(String key:new String[]{"shipping.pilot.delivery-assignments-policy-reference","shipping.pilot.delivery-assignments-policy-version","shipping.pilot.current-delivery-facts-policy-reference","shipping.pilot.current-delivery-facts-policy-version","shipping.pilot.environment","customer.rollout"}){
            var env=policy().withProperty(key,"INVALID");assertThrows(IllegalStateException.class,()->config.deliveryAssignments(source,env),key);
            assertThrows(IllegalStateException.class,()->config.deliveryAssignmentCandidates(source,env),key);
        }
        var env=policy();env.setActiveProfiles("production");assertThrows(IllegalStateException.class,()->config.deliveryAssignments(source,env));verifyNoInteractions(source);
        assertThrows(IllegalStateException.class,()->config.deliveryAssignmentCandidates(source,env));
    }
    @Test void livePolicyAndEnvironmentLossFailBeforeDatabaseAccess(){
        var source=mock(DataSource.class);var env=policy();var config=new DeliveryAssignmentConfiguration();var bean=config.deliveryAssignments(source,env);var candidates=config.deliveryAssignmentCandidates(source,env);
        env.setProperty("shipping.pilot.environment","LOCAL");
        assertThrows(IllegalStateException.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));
        assertThrows(IllegalStateException.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25));
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("shipping.pilot.current-delivery-facts-enabled","false");
        assertThrows(IllegalStateException.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));verifyNoInteractions(source);
        assertThrows(IllegalStateException.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25));verifyNoInteractions(source);
    }
}
