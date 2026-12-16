package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationReceiving;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PilotHandling;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-receiving-enabled", havingValue = "true")
public class PickupReceivingConfiguration {
    @Bean
    PickupStationReceiving pickupStationReceiving(DataSource source, Environment env,
                                                   PickupRequestReads orders, PilotHandling handling) {
        String mode = env.getProperty("shipping.pilot.environment", "");
        String policy = env.getProperty("shipping.pilot.pickup-policy-version", "");
        if (!current(env, mode, policy)) throw new IllegalStateException("PICKUP_RECEIVING_CONFIGURATION_INVALID");
        // The Station scope cannot admit Courier collection. The command provider owns that separate switch.
        var station = new JdbcStationReceivingScope(source, mode, () -> current(env, mode, policy));
        return new JdbcPickupStationReceiving(station, orders, handling);
    }

    static boolean current(Environment env, String mode, String policy) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres"))
                && profiles.stream().noneMatch(p -> Set.of("prod", "production", "demo", "migration").contains(p.toLowerCase(Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && Set.of("LOCAL", "TEST").contains(mode)
                && mode.equals(env.getProperty("shipping.pilot.environment"))
                && mode.equals(env.getProperty("identity.operations.environment"))
                && "true".equals(env.getProperty("identity.operations.enabled"))
                && "true".equals(env.getProperty("shipping.pilot.pickup-enabled"))
                && "true".equals(env.getProperty("shipping.pilot.pickup-receiving-enabled"))
                && !policy.isBlank() && policy.equals(env.getProperty("shipping.pilot.pickup-policy-version"));
    }
}
