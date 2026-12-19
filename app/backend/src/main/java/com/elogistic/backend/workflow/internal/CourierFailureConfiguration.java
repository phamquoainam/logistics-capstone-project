package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailureAttemptReads;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Dispatch supplies the held-parcel checks. The host supplies Booking mode and the single Orders provider. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.courier-failure-enabled", havingValue = "true")
public class CourierFailureConfiguration {
    @Bean
    CourierFailureReporting courierFailureReporting(Environment properties, DeliveryFailureAccess.Reporting reporting,
            CourierFailureAdmission.BookingCheck booking, FailedDeliveryCommands orders) {
        if (!(orders instanceof FailureAttemptReads initial)) throw new IllegalStateException("FAILURE_SOURCE_REQUIRED");
        var admission = new CourierFailureAdmission(properties.getProperty("shipping.pilot.environment"),
                booking, orders, reporting);
        return new CourierFailureReporting(reporting.selections(), initial, admission);
    }
}
