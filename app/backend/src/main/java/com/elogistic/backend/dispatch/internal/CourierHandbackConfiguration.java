package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CourierHandbacks;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbacks;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Bind the existing Native confirmation/recovery provider; no designation or custody write is added. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.courier-handback-enabled", havingValue = "true")
public class CourierHandbackConfiguration {
    static boolean current(Environment env) {
        return "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && env.getProperty("shipping.pilot.courier-failure-enabled", Boolean.class, false)
                && env.getProperty("shipping.pilot.courier-handback-enabled", Boolean.class, false);
    }

    @Bean CourierHandbacks courierHandbacks(DataSource source, Environment env,
            HandbackRequestReads orders, CourierHandbacks.Booking booking) {
        if (!current(env) || !(orders instanceof HandbackRequestReads.History)
                || !(orders instanceof HandbackRequestReads.CourierRecovery)
                || !(orders instanceof HandbackRequestReads.CourierCandidates candidates)
                || !(orders instanceof FailedDeliveryReads))
            throw new IllegalStateException("COURIER_HANDBACK_SOURCE_REQUIRED");
        var complete = (HandbackRequestReads & HandbackRequestReads.History
                & HandbackRequestReads.CourierRecovery & FailedDeliveryReads) orders;
        var evidence = new JdbcCourierHandbackEvidence(source, () -> current(env));
        return new JdbcCourierHandbacks(source, "TEST", () -> current(env), complete, booking,
                (access, station, courier, after, limit, projection) -> candidates.withCandidates(
                        access::requireCurrent, station, courier, after, limit,
                        page -> projection.apply(page.requests(), page.nextAfter())), evidence::pending);
    }
}
