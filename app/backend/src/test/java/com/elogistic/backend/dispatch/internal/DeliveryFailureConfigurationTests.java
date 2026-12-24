package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryFailureConfigurationTests {
    private final DataSource source = mock(DataSource.class);
    private AnnotationConfigApplicationContext host(boolean enabled, boolean reattempt, String... excluded) {
        var context = new AnnotationConfigApplicationContext();
        var env = context.getEnvironment();
        env.setActiveProfiles("customer", "identity", "postgres", "test");
        for (var profile : excluded) env.addActiveProfile(profile);
        env.getPropertySources().addFirst(new MapPropertySource("isolated", Map.of(
                "shipping.pilot.environment", "TEST", "customer.rollout", "SANDBOX",
                "shipping.pilot.courier-failure-enabled", enabled,
                "shipping.pilot.dispatcher-reattempt-enabled", reattempt)));
        context.registerBean(JdbcDeliveryAssignments.class, () -> new JdbcDeliveryAssignments(source, "TEST", () -> true));
        context.register(DeliveryFailureConfiguration.class);
        return context;
    }

    @Test void defaultOffAndExcludedProfilesExposeNoFailureOrReattemptAdapters() {
        try (var context = host(false, true)) {
            context.refresh();
            assertTrue(context.getBeansOfType(DeliveryFailureAccess.Reporting.class).isEmpty());
            assertTrue(context.getBeansOfType(DeliveryReattempts.class).isEmpty());
        }
        for (var profile : new String[]{"prod", "production", "demo", "migration"}) {
            try (var context = host(true, true, profile)) {
                context.refresh();
                assertTrue(context.getBeansOfType(DeliveryFailureAccess.Reporting.class).isEmpty());
                assertTrue(context.getBeansOfType(DeliveryReattempts.class).isEmpty());
            }
        }
        verifyNoInteractions(source);
    }

    @Test void reportingDoesNotEnableDispatcherMutation() {
        try (var context = host(true, false)) {
            context.refresh();
            assertEquals(1, context.getBeansOfType(DeliveryFailureAccess.Reporting.class).size());
            assertTrue(context.getBeansOfType(DeliveryReattempts.class).isEmpty());
            assertTrue(context.getBeansOfType(DeliveryReattempts.Originals.class).isEmpty());
            assertTrue(context.getBeansOfType(com.elogistic.backend.orders.api.CustomerReturnRequests.DropOffOrigin.class).isEmpty());
        }
        verifyNoInteractions(source);
    }

    @Test void explicitReattemptUsesExistingStoreWithoutDatabaseProvisioning() {
        try (var context = host(true, true)) {
            context.refresh();
            assertEquals(1, context.getBeansOfType(DeliveryReattempts.class).size());
            assertEquals(1, context.getBeansOfType(DeliveryReattempts.Originals.class).size());
        }
        try(var context=host(true,false)) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("returns",Map.of(
                    "shipping.pilot.customer-return-enabled",true,"shipping.pilot.courier-handback-enabled",true)));
            context.registerBean(DataSource.class,()->source);
            context.register(com.elogistic.backend.orders.internal.FailedDeliveryConfiguration.class);
            context.refresh();
            assertInstanceOf(com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnDropOffOrigins.class,
                    context.getBean(com.elogistic.backend.orders.api.CustomerReturnRequests.DropOffOrigin.class));
            assertEquals(1,context.getBeansOfType(com.elogistic.backend.orders.api.CustomerReturnRequests.class).size());
            assertTrue(context.getBeansOfType(DeliveryReattempts.class).isEmpty());
            assertEquals(1,context.getBeansOfType(com.elogistic.backend.dispatch.api.HandbackStations.Admission.class).size());
            assertInstanceOf(com.elogistic.backend.dispatch.internal.infrastructure.JdbcHandbackStations.class,
                    context.getBean(com.elogistic.backend.dispatch.api.HandbackStations.class));
        }
        verifyNoInteractions(source);
    }
}
