package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Reuses the owning assignment store; activation never provisions actor authority. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.courier-failure-enabled", havingValue = "true")
public class DeliveryFailureConfiguration {
    private static boolean current(Environment env) {
        return "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && env.getProperty("shipping.pilot.courier-failure-enabled", Boolean.class, false);
    }

    @Bean
    @ConditionalOnProperty(name="shipping.pilot.customer-return-enabled",havingValue="true")
    com.elogistic.backend.orders.api.CustomerReturnRequests.DropOffOrigin returnDropOffOrigin(
            javax.sql.DataSource source,Environment env) {
        if(!current(env))throw new IllegalStateException("FAILED_DELIVERY_TEST_POLICY_REQUIRED");
        return new com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnDropOffOrigins(source,()->current(env)
                &&env.getProperty("shipping.pilot.customer-return-enabled",Boolean.class,false));
    }

    @Bean DeliveryFailureAccess.Reporting deliveryFailureReporting(JdbcDeliveryAssignments assignments, Environment env) {
        if (!current(env)) throw new IllegalStateException("FAILED_DELIVERY_TEST_POLICY_REQUIRED");
        var lineage = assignments.reattempts(() -> current(env));
        return new DeliveryFailureAccess.Reporting(assignments.failureSelections(() -> current(env)),
                assignments.failureAccess(() -> current(env)), lineage::requireRecordedSuccessor);
    }

    @Bean
    @ConditionalOnProperty(name = "shipping.pilot.dispatcher-reattempt-enabled", havingValue = "true")
    DeliveryReattempts deliveryReattempts(JdbcDeliveryAssignments assignments, Environment env) {
        return assignments.reattempts(() -> current(env)
                && env.getProperty("shipping.pilot.dispatcher-reattempt-enabled", Boolean.class, false));
    }

    @Bean
    @ConditionalOnProperty(name = "shipping.pilot.dispatcher-reattempt-enabled", havingValue = "true")
    DeliveryReattempts.Originals deliveryReattemptOriginals(JdbcDeliveryAssignments assignments, Environment env) {
        return assignments.reattemptOriginals(() -> current(env)
                && env.getProperty("shipping.pilot.dispatcher-reattempt-enabled", Boolean.class, false));
    }
}
