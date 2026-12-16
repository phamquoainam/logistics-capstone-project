package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import com.elogistic.backend.orders.internal.infrastructure.JdbcTerminalDeliveryFacts;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
@Profile("customer & identity")
public class TerminalDeliveryConfiguration {
    private static boolean enabled(Environment env, String environment) {
        if (!env.getProperty("shipping.pilot.current-delivery-facts-enabled", Boolean.class, false)) return false;
        if (!Set.of("LOCAL", "TEST").contains(environment)
            || !environment.equals(env.getProperty("shipping.pilot.environment", "DISABLED"))
            || env.acceptsProfiles(Profiles.of("production", "prod"))
            || !"SANDBOX".equals(env.getProperty("customer.rollout"))
            || !"M4-CURRENT-DELIVERY-FACTS-20261206".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-reference"))
            || !"1".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-version"))) {
            throw new IllegalStateException("TERMINAL_DELIVERY_POLICY_UNAVAILABLE");
        }
        return true;
    }
    @Bean
    TerminalDeliveryFacts terminalDeliveryFacts(DataSource source, Environment env) {
        String environment = env.getProperty("shipping.pilot.environment", "DISABLED");
        // Explicit OFF preserves legacy Booking. Requested ON with invalid
        // policy must fail before activation, never silently skip its baseline.
        enabled(env, environment);
        return new JdbcTerminalDeliveryFacts(source, environment, () -> enabled(env, environment));
    }
}
