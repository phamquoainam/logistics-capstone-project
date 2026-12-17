package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Explicit TEST composition. The host must supply all owning providers, including Booking mode verification. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.courier-failure-enabled", havingValue = "true")
public class CourierFailureConfiguration {
    @Bean
    CourierFailureReporting courierFailureReporting(Environment properties, DeliveryFailureAccess.Selections selections,
            DeliveryFailureAccess access, DeliveryReattempts reattempts, CourierFailureAdmission.BookingCheck booking,
            FailedDeliveryCommands orders) {
        if (!(orders instanceof FailureAttemptReads initial)) throw new IllegalStateException("FAILURE_SOURCE_REQUIRED");
        var admission = new CourierFailureAdmission(properties.getProperty("shipping.pilot.environment"),
                booking, orders, access, reattempts);
        return new CourierFailureReporting(selections, initial, admission);
    }
}
