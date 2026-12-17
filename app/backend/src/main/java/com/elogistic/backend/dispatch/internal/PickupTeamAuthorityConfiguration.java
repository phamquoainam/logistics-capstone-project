package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.dispatch.internal.infrastructure.PickupTeamAuthority;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-team-read-enabled", havingValue = "true")
class PickupTeamAuthorityConfiguration {
    @Bean
    PickupTeamAuthority pickupTeamAuthority(DataSource source, Environment env) {
        BooleanSupplier current = () -> "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.courier-native.environment"))
                && "true".equals(env.getProperty("identity.courier-native.enabled"))
                && "true".equals(env.getProperty("shipping.pilot.pickup-enabled"))
                && "true".equals(env.getProperty("shipping.pilot.pickup-team-read-enabled"));
        if (!current.getAsBoolean()) throw new IllegalStateException("PICKUP_TEAM_CONFIGURATION_INVALID");
        return new JdbcStationReceivingScope(source, "TEST", () -> false, current).pickupTeamAuthority();
    }
}