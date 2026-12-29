package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.dispatch.internal.domain.PickupCourierCapacity;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupAssignmentHistory;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCourierSchedule;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.ZoneId;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupAssignmentHistoryConfigurationTests {
    private final DataSource source = mock(DataSource.class);

    private MockEnvironment settings(String mode) {
        var env = new MockEnvironment()
                .withProperty("shipping.pilot.environment", mode)
                .withProperty("identity.admin-dashboard.environment", mode)
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.pickup-policy-version", "v1");
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    private AnnotationConfigApplicationContext start(MockEnvironment env) {
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(env);
        context.registerBean(DataSource.class, () -> source);
        context.register(PickupAssignmentHistoryConfiguration.class,
                PickupAssignmentConfiguration.class, CourierPickupConfiguration.class);
        context.refresh();
        return context;
    }

    @Test void missingSwitchOrRequiredProfileDoesNotRegisterHistory() {
        var missing = settings("TEST");
        var disabled = settings("TEST").withProperty("shipping.pilot.pickup-enabled", "false");
        var incomplete = settings("LOCAL").withProperty("shipping.pilot.pickup-enabled", "true");
        incomplete.setActiveProfiles("identity", "customer");
        for (var env : new MockEnvironment[]{missing, disabled, incomplete}) {
            try (var context = start(env)) {
                assertTrue(context.getBeansOfType(PickupAssignmentHistory.Factory.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void exactlyOneHistoryFactoryWithoutStationOrCourierCommands() {
        for (var mode : new String[]{"TEST", "LOCAL"}) {
            try (var context = start(settings(mode).withProperty("shipping.pilot.pickup-enabled", "true"))) {
                assertInstanceOf(JdbcPickupAssignmentHistory.class, context.getBean(PickupAssignmentHistory.Factory.class));
                assertTrue(context.getBeansOfType(CourierPickupReads.class).isEmpty());
                assertTrue(context.getBeansOfType(com.elogistic.backend.dispatch.api.CourierPickupCommands.class).isEmpty());
                assertTrue(context.getBeansOfType(com.elogistic.backend.dispatch.api.PickupAssignmentCommands.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void invalidOrAmbiguousDeploymentFailsBeforeDatabaseAccess() {
        var config = new PickupAssignmentHistoryConfiguration();
        for (var key : new String[]{"customer.rollout", "shipping.pilot.environment",
                "identity.admin-dashboard.environment", "shipping.pilot.pickup-policy-version"}) {
            var env = settings("TEST").withProperty("shipping.pilot.pickup-enabled", "true").withProperty(key, "");
            assertThrows(IllegalStateException.class, () -> config.pickupAssignmentHistory(source, env));
        }
        for (var value : new String[]{" v1", "v1 ", "a".repeat(65)}) {
            var env = settings("TEST").withProperty("shipping.pilot.pickup-enabled", "true")
                    .withProperty("shipping.pilot.pickup-policy-version", value);
            assertThrows(IllegalStateException.class, () -> config.pickupAssignmentHistory(source, env));
        }
        for (var profile : new String[]{"Production", "prod", "demo", "migration"}) {
            var env = settings("LOCAL").withProperty("shipping.pilot.pickup-enabled", "true");
            env.addActiveProfile(profile);
            assertThrows(IllegalStateException.class, () -> config.pickupAssignmentHistory(source, env));
        }
        verifyNoInteractions(source);
    }

    @Test void missingOwningOrdersSourceDoesNotPublishPickupPorts() {
        for (var flag : new String[]{"shipping.pilot.pickup-assignment-enabled",
                "shipping.pilot.courier-pickup-read-enabled", "shipping.pilot.courier-pickup-command-enabled"}) {
            var env = settings("TEST").withProperty("shipping.pilot.pickup-enabled", "true")
                    .withProperty(flag, "true");
            var failure = assertThrows(org.springframework.beans.BeansException.class, () -> start(env));
            assertTrue(failure.getMessage().contains("PickupRequestReads"));
        }
        verifyNoInteractions(source);
    }

    @Test void oneCourierShiftCountsOnlyExplicitServiceRevisionsInTheSameStationWindow() {
        var prefix = "shipping.pilot.pickup-courier-roster-";
        var env = settings("TEST").withProperty(prefix + "enabled", "true");
        var json = """
                {"environment":"TEST","version":3,"shifts":[{
                 "courier":"00000000-0000-0000-0000-000000000001",
                 "station":{"id":"00000000-0000-0000-0000-000000000002","version":2},
                 "slot":{"ref":{"id":"00000000-0000-0000-0000-000000000003","version":1},
                 "start":"2026-12-31T01:00:00Z","end":"2026-12-31T03:00:00Z","zone":"Asia/Ho_Chi_Minh"},
                 "capacity":2%s}]}
                """;
        env.setProperty(prefix + "json", json.formatted(""));
        var legacy = JdbcPickupCourierSchedule.operatorRoster(env).orElseThrow().shifts().getFirst();
        var station = legacy.station();
        var base = legacy.slot();
        var eco = new Slot(new Ref(UUID.randomUUID(), 1), base.start(), base.end(), base.zone());
        var express = new Slot(new Ref(UUID.randomUUID(), 1), base.start(), base.end(), base.zone());
        assertTrue(legacy.covers(station, base));
        assertFalse(legacy.covers(station, eco));
        var aliases = """
                ,"sharedSlots":[{"id":"%s","version":1},{"id":"%s","version":1}]
                """.formatted(eco.ref().id(), express.ref().id());
        env.setProperty(prefix + "json", json.formatted(aliases));
        var roster = JdbcPickupCourierSchedule.operatorRoster(env).orElseThrow();
        var shift = roster.shifts().getFirst();
        assertFalse(shift.covers(new Ref(station.id(), 3), eco));
        assertFalse(shift.covers(station, new Slot(new Ref(eco.ref().id(), 2), base.start(), base.end(), base.zone())));
        assertFalse(shift.covers(station, new Slot(eco.ref(), base.start(), base.end().plusSeconds(1), base.zone())));
        assertFalse(shift.covers(station, new Slot(eco.ref(), base.start(), base.end(), ZoneId.of("UTC"))));
        assertThrows(IllegalArgumentException.class, () -> new Shift(shift.courier(), station, base, 2, List.of(base.ref())));
        var first = new Work(new Ref(UUID.randomUUID(), 1), station);
        var second = new Work(new Ref(UUID.randomUUID(), 1), station);
        var third = new Work(new Ref(UUID.randomUUID(), 1), station);
        var availability = PickupCourierCapacity.available("TEST", roster, shift.courier(), second,
                express, Set.of(first), Map.of(first, eco));
        assertEquals(express, availability.slot());
        assertEquals(1, availability.remaining());
        var full = assertThrows(IllegalStateException.class, () -> PickupCourierCapacity.available("TEST", roster,
                shift.courier(), third, base, Set.of(first, second), Map.of(first, eco, second, express)));
        assertEquals("PICKUP_COURIER_UNAVAILABLE", full.getMessage());
    }

    @Test void changedPolicyOrEnvironmentRevokesExistingHistory() {
        for (var key : new String[]{"shipping.pilot.pickup-enabled", "shipping.pilot.pickup-policy-version",
                "identity.admin-dashboard.environment", "shipping.pilot.environment", "customer.rollout"}) {
            var env = settings("TEST").withProperty("shipping.pilot.pickup-enabled", "true");
            assertTrue(PickupAssignmentHistoryConfiguration.current(env, "TEST", "v1"));
            env.setProperty(key, "changed");
            assertFalse(PickupAssignmentHistoryConfiguration.current(env, "TEST", "v1"));
        }
    }
}
