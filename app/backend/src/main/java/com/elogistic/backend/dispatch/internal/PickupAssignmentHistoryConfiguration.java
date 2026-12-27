package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupAssignmentHistory;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** The V89 participant in the Booking transaction. No Station or Courier command activation. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-enabled", havingValue = "true")
public class PickupAssignmentHistoryConfiguration {
    @Bean
    PickupAssignmentHistory.Factory pickupAssignmentHistory(DataSource source, Environment env) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        String policy = env.getProperty("shipping.pilot.pickup-policy-version", "");
        if (!current(env, mode, policy)) throw new IllegalStateException("PICKUP_HISTORY_CONFIGURATION_INVALID");
        return new JdbcPickupAssignmentHistory(source, mode,
                () -> current(env, mode, policy) ? Optional.of(policy) : Optional.empty(),
                "true".equals(env.getProperty("shipping.pilot.pickup-recovery-enabled")));
    }

    static boolean current(Environment env, String mode, String policy) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres"))
                && profiles.stream().noneMatch(p -> Set.of("prod", "production", "demo", "migration")
                        .contains(p.toLowerCase(Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && Set.of("LOCAL", "TEST").contains(mode)
                && mode.equals(env.getProperty("shipping.pilot.environment"))
                && mode.equals(env.getProperty("identity.admin-dashboard.environment"))
                && "true".equals(env.getProperty("shipping.pilot.pickup-enabled"))
                && !policy.isBlank() && policy.length() <= 64 && policy.equals(policy.strip())
                && policy.equals(env.getProperty("shipping.pilot.pickup-policy-version"));
    }
}
