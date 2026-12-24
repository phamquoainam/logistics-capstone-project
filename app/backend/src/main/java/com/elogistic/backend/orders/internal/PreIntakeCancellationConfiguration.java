package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Explicit isolated TEST composition; the provider still requires its exact migrated database. */
@Configuration
@Profile("customer & identity & postgres & pre-intake-test & !prod & !production & !demo & !migration")
public class PreIntakeCancellationConfiguration {
    @Bean JdbcPreIntakeCancellations customerCancellations(DataSource source, Environment environment) {
        if (!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                || !environment.getProperty("identity.operations.enabled", Boolean.class, false)
                || !environment.getProperty("shipping.pilot.delivery-restrictions-enabled", Boolean.class, false))
            throw new IllegalStateException("CANCELLATION_TEST_POLICY_REQUIRED");
        return new JdbcPreIntakeCancellations(source, "TEST", () -> environment.matchesProfiles("pre-intake-test"),
                environment.getProperty("shipping.pilot.cancellation-database"));
    }
}
