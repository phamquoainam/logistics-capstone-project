package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCurrentDeliveryFacts;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration
@Profile("customer & identity")
public class CurrentDeliveryConfiguration {
    @Bean
    JdbcCurrentDeliveryFacts currentDeliveryFacts(DataSource source, DestinationDeliveryFacts physical,
                                                  TerminalDeliveryFacts terminal, Environment env) {
        String environment = env.getProperty("shipping.pilot.environment", "DISABLED");
        return new JdbcCurrentDeliveryFacts(source, physical, terminal, environment, () ->
            Set.of("LOCAL", "TEST").contains(environment)
                && environment.equals(env.getProperty("shipping.pilot.environment", "DISABLED"))
                && !env.acceptsProfiles(Profiles.of("production", "prod"))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && env.getProperty("shipping.pilot.current-delivery-facts-enabled", Boolean.class, false)
                && "M4-CURRENT-DELIVERY-FACTS-20261206".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-reference"))
                && "1".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-version")));
    }
}
