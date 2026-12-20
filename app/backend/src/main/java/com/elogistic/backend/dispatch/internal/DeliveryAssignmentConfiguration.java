package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignmentCandidates;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Explicit LOCAL/TEST activation, independent of runtime actor provisioning. */
@Configuration
@Profile("customer & identity")
public class DeliveryAssignmentConfiguration {
    private static final String FAILURE_ENABLED = "shipping.pilot.courier-failure-enabled";
    private static final String REATTEMPT = "shipping.pilot.dispatcher-reattempt-enabled";

    private static BooleanSupplier reattemptEnabled(Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        BooleanSupplier available = () -> "true".equals(env.getProperty(REATTEMPT))
                && "true".equals(env.getProperty(FAILURE_ENABLED)) && enabled(env, environment)
                && !env.acceptsProfiles(Profiles.of("migration", "demo"));
        if (!available.getAsBoolean()) throw new IllegalStateException("REATTEMPT_SOURCE_UNAVAILABLE");
        return available;
    }

    @Bean
    @Profile("postgres")
    @ConditionalOnProperty(name = REATTEMPT, havingValue = "true")
    DeliveryReattempts dispatcherReattempts(JdbcDeliveryAssignments store, Environment env) {
        return store.reattempts(reattemptEnabled(env));
    }

    @Bean
    @Profile("postgres")
    @ConditionalOnProperty(name = REATTEMPT, havingValue = "true")
    DeliveryReattempts.Originals reattemptOriginals(JdbcDeliveryAssignments store, Environment env) {
        return store.reattemptOriginals(reattemptEnabled(env));
    }

    /** Use the existing assignment issuer and retain both switches on the originating transaction. */
    @Bean
    @Profile("postgres")
    @ConditionalOnProperty(name = FAILURE_ENABLED, havingValue = "true")
    DeliveryFailureAccess.Reporting courierFailureSources(JdbcDeliveryAssignments assignments, Environment env) {
        String environment = env.getProperty("shipping.pilot.environment", "DISABLED");
        BooleanSupplier available = () -> "true".equalsIgnoreCase(env.getProperty(FAILURE_ENABLED))
                && enabled(env, environment);
        if (!available.getAsBoolean()) throw new IllegalStateException("COURIER_FAILURE_SOURCE_UNAVAILABLE");
        return new DeliveryFailureAccess.Reporting(assignments.failureSelections(available),
                assignments.failureAccess(available), assignments.reattempts(available)::requireRecordedSuccessor);
    }

    private static boolean enabled(Environment env, String environment) {
        if (!env.getProperty("shipping.pilot.delivery-assignments-enabled", Boolean.class, false)) return false;
        if (!Set.of("LOCAL", "TEST").contains(environment)
            || !environment.equals(env.getProperty("shipping.pilot.environment", "DISABLED"))
            || env.acceptsProfiles(Profiles.of("production", "prod"))
            || !"SANDBOX".equals(env.getProperty("customer.rollout"))
            || !"M4-DELIVERY-ASSIGNMENT-LOCAL-20261206".equals(env.getProperty("shipping.pilot.delivery-assignments-policy-reference"))
            || !"1".equals(env.getProperty("shipping.pilot.delivery-assignments-policy-version"))
            || !env.getProperty("shipping.pilot.current-delivery-facts-enabled", Boolean.class, false)
            || !"M4-CURRENT-DELIVERY-FACTS-20261206".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-reference"))
            || !"1".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-version"))) {
            throw new IllegalStateException("DELIVERY_ASSIGNMENT_POLICY_UNAVAILABLE");
        }
        return true;
    }

    @Bean
    JdbcDeliveryAssignmentCandidates deliveryAssignmentCandidates(DataSource source, Environment env) {
        String environment = env.getProperty("shipping.pilot.environment", "DISABLED");
        enabled(env, environment);
        return new JdbcDeliveryAssignmentCandidates(source, environment, () -> enabled(env, environment));
    }

    @Bean
    JdbcDeliveryAssignments deliveryAssignments(DataSource source, Environment env) {
        String environment = env.getProperty("shipping.pilot.environment", "DISABLED");
        enabled(env, environment);
        return new JdbcDeliveryAssignments(source, environment, () -> enabled(env, environment));
    }
}
