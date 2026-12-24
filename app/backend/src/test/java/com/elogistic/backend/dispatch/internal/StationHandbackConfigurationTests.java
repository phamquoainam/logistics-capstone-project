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

    @Test void noDefaultBeanAndNoFallbackWhenOrdersIsMissing() {
        var source = mock(DataSource.class);
        for (int mask = 0; mask < 3; mask++) {
            try (var context = new AnnotationConfigApplicationContext()) {
                var env = isolated();
                if (mask != 2) env.setProperty("shipping.pilot.station-handback-enabled", "true");
                context.setEnvironment(env);
                context.register(StationHandbackConfiguration.class);
                context.registerBean(DataSource.class, () -> source);
                if ((mask & 1) != 0) context.registerBean(HandbackRequestReads.class, () -> mock(HandbackRequestReads.class));
                if (mask == 0) {
                    assertThrows(UnsatisfiedDependencyException.class, context::refresh);
                } else {
                    context.refresh();
                    assertEquals(mask == 1 ? 1 : 0, context.getBeansOfType(StationHandbackInbox.class).size());
                    assertEquals(mask == 1 ? 1 : 0, context.getBeansOfType(JdbcStationHandbackQueue.Admission.class).size());
                }
            }
        }
        verifyNoInteractions(source);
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
