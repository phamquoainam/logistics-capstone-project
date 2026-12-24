package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import com.elogistic.backend.workflow.internal.web.CourierFailureHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierFailureConfigurationTests {
    private interface Orders extends FailedDeliveryCommands, FailureAttemptReads {}

    private AnnotationConfigApplicationContext host(boolean enabled, String environment, FailedDeliveryCommands orders, String... excluded) {
        var host = new AnnotationConfigApplicationContext();
        var env = host.getEnvironment();
        env.setActiveProfiles("customer", "identity", "postgres");
        for(String profile:excluded)env.addActiveProfile(profile);
        env.getPropertySources().addFirst(new MapPropertySource("test", enabled
                ? Map.of("shipping.pilot.environment", environment, "shipping.pilot.courier-failure-enabled", "true")
                : Map.of("shipping.pilot.environment", environment)));
        host.register(CourierFailureConfiguration.class, CourierFailureHttp.class);
        if (enabled) {
            host.registerBean(DeliveryFailureAccess.Reporting.class, () -> new DeliveryFailureAccess.Reporting(
                    mock(DeliveryFailureAccess.Selections.class), mock(DeliveryFailureAccess.class),
                    mock(DeliveryFailureAccess.Recorded.class)));
            host.registerBean(com.elogistic.backend.orders.api.PendingCodBookings.Modes.class,
                    () -> mock(com.elogistic.backend.orders.api.PendingCodBookings.Modes.class));
            host.registerBean(FailedDeliveryCommands.class, () -> orders);
            host.registerBean(CourierAdmission.class, () -> mock(CourierAdmission.class));
            host.registerBean("courierRequests", StaffRequestContext.class, () -> mock(StaffRequestContext.class));
        }
        return host;
    }

    @Test void defaultContextRegistersNeitherReportingNorHttp() {
        try (var host = host(false, "TEST", null)) {
            host.refresh();
            assertTrue(host.getBeansOfType(CourierFailureReporting.class).isEmpty());
            assertTrue(host.getBeansOfType(CourierFailureHttp.class).isEmpty());
        }
    }

    @Test void excludedProfilesCannotRegisterFailureHttpEvenWithTestSettings() {
        for(String excluded:java.util.List.of("production","prod","demo","migration")) {
            try(var host=host(true,"TEST",mock(Orders.class),excluded)) {
                host.refresh();
                assertTrue(host.getBeansOfType(CourierFailureReporting.class).isEmpty());
                assertTrue(host.getBeansOfType(CourierFailureHttp.class).isEmpty());
            }
        }
    }

    @Test void enabledLocalAndTestUseOneOrdersProviderAndOneController() {
        for (String environment : java.util.List.of("LOCAL", "TEST")) {
            var source = mock(Orders.class);
            try (var host = host(true, environment, source)) {
                host.refresh();
                assertSame(source, host.getBean(FailedDeliveryCommands.class));
                assertEquals(1, host.getBeansOfType(CourierFailureReporting.class).size());
                assertEquals(1, host.getBeansOfType(CourierFailureHttp.class).size());
                verifyNoInteractions(source);
            }
        }
    }

    @Test void rejectsOtherEnvironmentsAndAnUnrelatedRootReader() {
        try (var host = host(true, "PRODUCTION", mock(Orders.class))) {
            assertThrows(BeansException.class, host::refresh);
        }
        try (var host = host(true, "TEST", mock(FailedDeliveryCommands.class))) {
            host.registerBean(FailureAttemptReads.class, () -> mock(FailureAttemptReads.class));
            assertThrows(BeansException.class, host::refresh);
        }
    }

    @Test void bookingAdapterRequiresAnExplicitNonCodResultAndRetainsOwningCallbacks() {
        var modes = mock(com.elogistic.backend.orders.api.PendingCodBookings.Modes.class);
        var admission = mock(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access.class);
        var binding = new com.elogistic.backend.orders.api.StationParcelReads.Binding(java.util.UUID.randomUUID(), java.util.UUID.randomUUID());
        Runnable rejectCod = mock(Runnable.class), verifyReleased = mock(Runnable.class);
        var check = new CourierFailureConfiguration().failureBookingCheck(modes);
        assertFalse(check.nonCod(admission, binding, rejectCod, verifyReleased));
        when(modes.verifyMode(admission, binding, rejectCod, verifyReleased))
                .thenReturn(com.elogistic.backend.orders.api.PendingCodBookings.Mode.COD,
                        com.elogistic.backend.orders.api.PendingCodBookings.Mode.NON_COD);
        assertFalse(check.nonCod(admission, binding, rejectCod, verifyReleased));
        assertTrue(check.nonCod(admission, binding, rejectCod, verifyReleased));
        verify(modes, times(3)).verifyMode(admission, binding, rejectCod, verifyReleased);
    }
}
