package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CourierSites;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CodStationConfigurationTests {
    private static final Instant START = Instant.parse("2026-12-17T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(START, ZoneOffset.UTC);
    private static final String ENABLED = "shipping.pilot.cod-recovery-enabled";

    private static MockEnvironment sandbox(String mode) {
        var env = new MockEnvironment().withProperty("identity.courier-native.enabled", "true")
                .withProperty("identity.courier-native.environment", mode)
                .withProperty("shipping.pilot.environment", mode)
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.cod-policy-reference", "BUSINESS_COD_CASH_V1")
                .withProperty("shipping.pilot.cod-policy-from", "2026-12-17T00:00:00.000Z")
                .withProperty("shipping.pilot.cod-policy-until", START.plusSeconds(60).toString());
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    private static int beans(MockEnvironment env) {
        var source = mock(DataSource.class);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.getBeanFactory().registerSingleton("dataSource", source);
            context.getBeanFactory().registerSingleton("identityHttpClock", CLOCK);
            context.register(CodStationConfiguration.class);
            context.refresh();
            return context.getBeansOfType(CourierSites.CodStations.class).size();
        } finally {
            verifyNoInteractions(source);
        }
    }

    @Test void pickupAndPreReleaseFlagsCannotActivateRecovery() {
        var unrelated = sandbox("TEST").withProperty("shipping.pilot.pickup-enabled", "true")
                .withProperty("shipping.pilot.pickup-receiving-enabled", "true")
                .withProperty("shipping.pilot.cod-dispatch-enabled", "true");
        assertEquals(0, beans(unrelated));
        for (var mode : List.of("LOCAL", "TEST")) {
            var env = sandbox(mode).withProperty(ENABLED, "true");
            assertEquals(1, beans(env));
            env.setActiveProfiles("customer", "identity");
            assertEquals(0, beans(env));
        }
    }

    @Test void changedPolicyOrAdmissionCannotKeepTheOriginalBindingAlive() {
        var env = sandbox("TEST").withProperty(ENABLED, "true");
        var original = CodStationConfiguration.Binding.from(env);
        assertTrue(original.current(env, CLOCK));
        for (var key : List.of(ENABLED, "identity.courier-native.enabled", "identity.courier-native.environment",
                "shipping.pilot.environment", "customer.rollout", "shipping.pilot.cod-policy-reference",
                "shipping.pilot.cod-policy-from", "shipping.pilot.cod-policy-until", "server.forward-headers-strategy")) {
            var changed = sandbox("TEST").withProperty(ENABLED, "true").withProperty(key, "invalid");
            assertFalse(original.current(changed, CLOCK), key);
        }
        env.setProperty("shipping.pilot.cod-policy-until", START.plusSeconds(90).toString());
        assertFalse(original.current(env, CLOCK));
        for (String profile : List.of("production", "PROD", "migration", "demo")) {
            var changed = sandbox("TEST").withProperty(ENABLED, "true");
            changed.addActiveProfile(profile);
            assertFalse(original.current(changed, CLOCK));
        }
    }

    @Test void originalPolicyWindowCannotBeExtendedOrUsedAtExpiry() {
        var env = sandbox("TEST").withProperty(ENABLED, "true");
        var binding = CodStationConfiguration.Binding.from(env);
        assertFalse(binding.current(env, Clock.fixed(START.minusNanos(1), ZoneOffset.UTC)));
        assertFalse(binding.current(env, Clock.fixed(START.plusSeconds(60), ZoneOffset.UTC)));
        assertThrows(IllegalStateException.class, () -> new CodStationConfiguration()
                .codStations(mock(DataSource.class), sandbox("PRODUCTION").withProperty(ENABLED, "true"), CLOCK));

        // A window may contain now but have boundaries the original Quote cannot persist.
        var start = "shipping.pilot.cod-policy-from";
        var end = "shipping.pilot.cod-policy-until";
        for (var mode : List.of("LOCAL", "TEST")) {
            var valid = sandbox(mode).withProperty(ENABLED, "true")
                    .withProperty(start, START.minusNanos(1_000).toString())
                    .withProperty(end, START.plusNanos(1_000).toString());
            assertEquals(1, beans(valid));
            for (var boundary : List.of(start, end)) {
                var invalid = sandbox(mode).withProperty(ENABLED, "true")
                        .withProperty(boundary, (boundary.equals(start) ? START.minusNanos(1) : START.plusNanos(1)).toString());
                var source = mock(DataSource.class);
                assertThrows(IllegalStateException.class, () -> new CodStationConfiguration()
                        .codStations(source, invalid, CLOCK), boundary);
                verifyNoInteractions(source);
            }
        }
    }
}
