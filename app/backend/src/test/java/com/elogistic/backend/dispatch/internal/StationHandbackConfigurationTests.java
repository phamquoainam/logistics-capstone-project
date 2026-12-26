package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackQueue;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import javax.sql.DataSource;
import java.util.List;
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
    @Test void returnReceiptBindingRequiresExplicitLiveTestPolicy() {
        var env=isolated();
        assertFalse(ReturnHandoverConfiguration.current(env));
        env.setProperty("shipping.pilot.return-handover-enabled","true");
        assertTrue(ReturnHandoverConfiguration.current(env));
        for(var key:List.of("identity.operations.enabled","identity.operations.environment",
                "shipping.pilot.environment","customer.rollout","shipping.pilot.return-handover-enabled")) {
            var value=env.getProperty(key);env.setProperty(key,"LOCAL");
            assertFalse(ReturnHandoverConfiguration.current(env));env.setProperty(key,value);
        }
        for(var profile:List.of("prod","PRODUCTION","demo","migration")) {
            env.setActiveProfiles("customer","identity","postgres","test",profile);
            assertFalse(ReturnHandoverConfiguration.current(env));
        }
        env.setActiveProfiles("customer","identity","test");
        assertFalse(ReturnHandoverConfiguration.current(env));
    }
}
