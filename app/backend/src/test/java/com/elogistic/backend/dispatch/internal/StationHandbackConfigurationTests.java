package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackQueue;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.UnsatisfiedDependencyException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationHandbackConfigurationTests {
    private MockEnvironment isolated() {
        var env = new MockEnvironment().withProperty("identity.operations.enabled", "true")
                .withProperty("identity.operations.environment", "TEST")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX");
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        return env;
    }

    @Test void noDefaultBeanAndNoFallbackWhenEitherOwnerIsMissing() {
        for (int mask = 0; mask < 5; mask++) {
            try (var context = new AnnotationConfigApplicationContext()) {
                var env = isolated();
                if (mask != 4) env.setProperty("shipping.pilot.station-handback-enabled", "true");
                context.setEnvironment(env);
                context.register(StationHandbackConfiguration.class);
                context.registerBean(DataSource.class, () -> mock(DataSource.class));
                if ((mask & 1) != 0) context.registerBean(HandbackRequestReads.class, () -> mock(HandbackRequestReads.class));
                if ((mask & 2) != 0) context.registerBean(JdbcStationHandbackQueue.Admission.class,
                        () -> mock(JdbcStationHandbackQueue.Admission.class));
                if (mask < 3) {
                    assertThrows(UnsatisfiedDependencyException.class, context::refresh);
                } else {
                    context.refresh();
                    assertEquals(mask == 3 ? 1 : 0, context.getBeansOfType(StationHandbackInbox.class).size());
                }
            }
        }
    }

    @Test void bothTestBindingsAndLiveSandboxAreRequired() {
        var env = isolated();
        assertFalse(StationHandbackConfiguration.current(env));
        env.setProperty("shipping.pilot.station-handback-enabled", "true");
        assertTrue(StationHandbackConfiguration.current(env));
        for (String property : new String[]{"identity.operations.environment", "shipping.pilot.environment",
                "identity.operations.enabled", "customer.rollout", "shipping.pilot.station-handback-enabled"}) {
            var previous = env.getProperty(property);
            env.setProperty(property, "LOCAL");
            assertFalse(StationHandbackConfiguration.current(env));
            env.setProperty(property, previous);
        }
        for (String profile : new String[]{"prod", "PRODUCTION", "migration", "demo"}) {
            env.setActiveProfiles("customer", "identity", "postgres", "test", profile);
            assertFalse(StationHandbackConfiguration.current(env));
        }
    }
}
