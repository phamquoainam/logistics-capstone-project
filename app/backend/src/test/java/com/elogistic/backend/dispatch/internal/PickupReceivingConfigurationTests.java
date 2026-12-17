package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PilotHandling;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.UnsatisfiedDependencyException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupReceivingConfigurationTests {
    private static MockEnvironment sandbox() {
        var env = new MockEnvironment().withProperty("identity.operations.enabled", "true")
                .withProperty("identity.operations.environment", "TEST")
                .withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.pickup-enabled", "true")
                .withProperty("shipping.pilot.pickup-policy-version", "test-policy");
        env.setActiveProfiles("customer", "identity", "postgres");
        return env;
    }

    @Test void stationBeanDefaultsOffAndNeedsTheOrdersSource() {
        var env = sandbox();
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setEnvironment(env);
            context.register(PickupReceivingConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(PickupStationReceiving.class).isEmpty());
        }
        env.setProperty("shipping.pilot.pickup-receiving-enabled", "true");
        var source = mock(DataSource.class);
        var handling = mock(PilotHandling.class);
        for (boolean withOrders : new boolean[]{false, true}) {
            try (var context = new AnnotationConfigApplicationContext()) {
                context.setEnvironment(env);
                context.register(PickupReceivingConfiguration.class);
                context.registerBean(DataSource.class, () -> source);
                context.registerBean(PilotHandling.class, () -> handling);
                if (withOrders) context.registerBean(PickupRequestReads.class, () -> mock(PickupRequestReads.class));
                if (withOrders) {
                    context.refresh();
                    assertEquals(1, context.getBeansOfType(PickupStationReceiving.class).size());
                } else {
                    var failure = assertThrows(UnsatisfiedDependencyException.class, context::refresh);
                    assertTrue(failure.getMessage().contains("PickupRequestReads"));
                }
            }
        }
        verifyNoInteractions(source, handling);
    }

    @Test void policyOrEnvironmentDriftDisablesTheOriginalScope() {
        var env = sandbox().withProperty("shipping.pilot.pickup-receiving-enabled", "true");
        assertTrue(PickupReceivingConfiguration.current(env, "TEST", "test-policy"));
        for (String name : new String[]{"shipping.pilot.pickup-enabled", "shipping.pilot.pickup-receiving-enabled",
                "shipping.pilot.pickup-policy-version", "identity.operations.enabled", "identity.operations.environment",
                "customer.rollout", "shipping.pilot.environment"}) {
            String before = env.getProperty(name);
            env.setProperty(name, "false");
            assertFalse(PickupReceivingConfiguration.current(env, "TEST", "test-policy"), name);
            env.setProperty(name, before);
        }
        env.setActiveProfiles("customer", "identity", "postgres", "PRODUCTION");
        assertFalse(PickupReceivingConfiguration.current(env, "TEST", "test-policy"));
    }
}
