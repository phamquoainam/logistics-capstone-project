package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.CourierPickupConfiguration;
import com.elogistic.backend.dispatch.internal.PickupAssignmentHistoryConfiguration;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.PickupTeamAuthority;
import com.elogistic.backend.workflow.internal.web.PickupTeamHttp;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.workflow.internal.web.CourierPickupCommandsHttp;
import com.elogistic.backend.workflow.internal.web.CourierPickupHttp;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierPickupConfigurationTests {
    private static final String READ = "shipping.pilot.courier-pickup-read-enabled";
    private static final String WRITE = "shipping.pilot.courier-pickup-command-enabled";
    private final DataSource source = mock(DataSource.class);
    private final PickupRequestReads requests = mock(PickupRequestReads.class);

    private MockEnvironment settings() {
        var env = new MockEnvironment()
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("identity.admin-dashboard.environment", "TEST")
                .withProperty("identity.courier-native.environment", "TEST")
                .withProperty("identity.courier-native.enabled", "true")
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.pickup-enabled", "true")
                .withProperty("shipping.pilot.pickup-policy-version", "v1");
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    private AnnotationConfigApplicationContext start(MockEnvironment env) {
        return start(env, false);
    }

    private AnnotationConfigApplicationContext start(MockEnvironment env, boolean hasIssuer) {
        var ctx = new AnnotationConfigApplicationContext();
        ctx.setEnvironment(env);
        ctx.registerBean(DataSource.class, () -> source);
        ctx.registerBean(PickupRequestReads.class, () -> requests);
        if (hasIssuer) ctx.registerBean(PickupTeamAuthority.class, () -> mock(PickupTeamAuthority.class));
        ctx.register(PickupTeamHttp.class);
        ctx.registerBean(CarrierNetworkReads.class, () -> mock(CarrierNetworkReads.class));
        ctx.registerBean(OperationsCoverageReads.class, () -> mock(OperationsCoverageReads.class));
        ctx.registerBean(CourierAdmission.class, () -> mock(CourierAdmission.class));
        ctx.registerBean("courierRequests", StaffRequestContext.class, () -> mock(StaffRequestContext.class));
        ctx.register(PickupAssignmentHistoryConfiguration.class, CourierPickupWorkflowConfiguration.class,
                CourierPickupConfiguration.class, CourierPickupHttp.class, CourierPickupCommandsHttp.class);
        ctx.refresh();
        return ctx;
    }

    private void verifyPorts(MockEnvironment env, int read, int write) {
        try (var ctx = start(env)) {
            assertTrue(ctx.getBeansOfType(PickupTeamHttp.class).isEmpty());
            assertTrue(ctx.getBeansOfType(PickupTeamReads.class).isEmpty());
            assertEquals(read, ctx.getBeansOfType(CourierPickupHttp.class).size());
            assertEquals(read, ctx.getBeansOfType(CourierPickupReads.class).size());
            assertEquals(write, ctx.getBeansOfType(CourierPickupCommandsHttp.class).size());
            assertEquals(write, ctx.getBeansOfType(CourierPickupCommands.class).size());
            assertEquals(write, ctx.getBeansOfType(PickupAssignmentHistory.Change.class).size());
            assertEquals(1, ctx.getBeansOfType(PickupAssignmentHistory.Factory.class).size());
            assertTrue(ctx.getBeansOfType(JdbcPickupStationCommands.class).isEmpty());
            if (write == 1) assertTrue(ctx.getBean(PickupEligibility.class).currentRoster().isEmpty());
        }
        verifyNoInteractions(source, requests);
    }

    @Test void pickupTeamRequiresSeparateIssuerAndExplicitRosterWithoutCommandAccess() {
        var env = settings().withProperty("shipping.pilot.pickup-team-read-enabled","true");
        assertThrows(BeanCreationException.class, () -> start(env,true));
        env.setProperty("shipping.pilot.pickup-team-roster-json", """
                {"environment":"TEST","version":1,"shifts":[{"teamCode":"A","station":{"id":"%s","version":1},
                "leader":"%s","members":["%s"],"start":"2026-12-16T01:00:00Z","end":"2026-12-16T08:00:00Z"}]}
                """.formatted(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()));
        assertThrows(BeanCreationException.class, () -> start(env));
        try (var ctx = start(env,true)) {
            assertEquals(1,ctx.getBeansOfType(PickupTeamReads.class).size());
            assertEquals(1,ctx.getBeansOfType(PickupTeamHttp.class).size());
            assertTrue(ctx.getBeansOfType(CourierPickupCommands.class).isEmpty());
            assertTrue(ctx.getBeansOfType(CourierPickupReads.class).isEmpty());
        }
        verifyNoInteractions(source,requests);
    }

    @Test void pickupEndpointsAndProvidersDefaultOff() {
        verifyPorts(settings(), 0, 0);
    }

    @Test void readerDoesNotPublishCommandsAndCommandDoesNotPublishReader() {
        verifyPorts(settings().withProperty(READ, "true"), 1, 0);
        verifyPorts(settings().withProperty(WRITE, "true"), 0, 1);
    }

    @Test void combinedCourierHasOneOfEachPortAndNoDispatcher() {
        verifyPorts(settings().withProperty(READ, "true").withProperty(WRITE, "true"), 1, 1);
    }

    @Test void invalidNativeScopePreventsStartup() {
        for (var flag : new String[]{READ, WRITE}) {
            for (var key : new String[]{"identity.courier-native.environment", "identity.courier-native.enabled",
                    "shipping.pilot.pickup-enabled", "server.forward-headers-strategy"}) {
                var env = settings().withProperty(flag, "true").withProperty(key, "invalid");
                var error = assertThrows(BeanCreationException.class, () -> start(env));
                assertEquals("COURIER_PICKUP_CONFIGURATION_INVALID", error.getMostSpecificCause().getMessage());
            }
        }
        verifyNoInteractions(source, requests);
    }

    @Test void liveFlagAndPolicyLossDenyBeforeReadingTasksOrResolvingKeys() {
        var env = settings().withProperty(READ, "true").withProperty(WRITE, "true");
        try (var ctx = start(env)) {
            var reads = ctx.getBean(CourierPickupReads.class);
            var commands = ctx.getBean(CourierPickupCommands.class);
            var caller = mock(DeliveryAssignments.CourierAccess.class);
            TransactionSynchronizationManager.bindResource(source, mock(ConnectionHolder.class));
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.initSynchronization();
            try {
                for (var key : new String[]{"shipping.pilot.pickup-policy-version", "identity.courier-native.enabled",
                        "identity.courier-native.environment", "shipping.pilot.pickup-enabled", "customer.rollout",
                        "server.forward-headers-strategy"}) {
                    var saved = env.getProperty(key, "NONE");
                    env.setProperty(key, "changed");
                    assertThrows(CourierSites.ScopeChanged.class, () -> reads.list(caller, null, 10));
                    assertThrows(CourierSites.ScopeChanged.class, () -> commands.lookup(caller, UUID.randomUUID(), UUID.randomUUID()));
                    env.setProperty(key, saved);
                }
                env.setProperty(READ, "false");
                env.setProperty(WRITE, "false");
                assertThrows(CourierSites.ScopeChanged.class, () -> reads.detail(caller, UUID.randomUUID()));
                assertThrows(CourierSites.ScopeChanged.class, () -> commands.lookup(caller, UUID.randomUUID(), UUID.randomUUID()));
                verifyNoInteractions(source, requests, caller);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
                TransactionSynchronizationManager.setActualTransactionActive(false);
                TransactionSynchronizationManager.unbindResource(source);
            }
        }
    }
}
