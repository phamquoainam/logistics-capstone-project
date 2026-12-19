package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDeliveryAssignmentCandidates;
import java.util.Set;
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
