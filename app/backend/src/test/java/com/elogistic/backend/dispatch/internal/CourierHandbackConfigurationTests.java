package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CourierHandbacks;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierHandbackConfigurationTests {
    private interface Orders extends HandbackRequestReads, HandbackRequestReads.History,
            HandbackRequestReads.CourierRecovery, HandbackRequestReads.CourierCandidates, FailedDeliveryReads {}
    private MockEnvironment policy() {
        return new MockEnvironment().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("customer.rollout", "SANDBOX")
                .withProperty("shipping.pilot.courier-failure-enabled", "true")
                .withProperty("shipping.pilot.courier-handback-enabled", "true");
    }

    @Test void defaultOffAndExcludedProfilesRegisterNoNativeProvider() {
        for (var excluded : new String[]{"", "prod", "production", "demo", "migration"}) {
            try (var host = new AnnotationConfigApplicationContext()) {
                var env = policy();
                env.setActiveProfiles("customer", "identity", "postgres", "test");
                if (excluded.isEmpty()) env.setProperty("shipping.pilot.courier-handback-enabled", "false");
                else env.addActiveProfile(excluded);
                host.setEnvironment(env);host.register(CourierHandbackConfiguration.class);host.refresh();
                assertTrue(host.getBeansOfType(CourierHandbacks.class).isEmpty());
            }
        }
    }

    @Test void onlyOneCompleteOrdersProviderMaySupplyNativeConfirmationAndRecovery() {
        var source = mock(DataSource.class);var booking = mock(CourierHandbacks.Booking.class);
        var config = new CourierHandbackConfiguration();var env = policy();var orders = mock(Orders.class);
        assertNotNull(config.courierHandbacks(source, env, orders, booking));
        assertThrows(IllegalStateException.class, () -> config.courierHandbacks(source, env, mock(HandbackRequestReads.class), booking));
        env.setProperty("shipping.pilot.courier-failure-enabled", "false");
        assertThrows(IllegalStateException.class, () -> config.courierHandbacks(source, env, orders, booking));
        verifyNoInteractions(source, booking, orders);
    }
}
