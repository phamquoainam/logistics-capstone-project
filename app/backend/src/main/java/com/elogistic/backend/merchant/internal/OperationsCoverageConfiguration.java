package com.elogistic.backend.merchant.internal;

import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import com.elogistic.backend.platform.api.TestOperationsCalendar;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Own the adapter composition here so other modules inject only the public port. */
@Configuration @Profile("customer & identity")
public class OperationsCoverageConfiguration {
    @Bean public OperationsCoverageReads operationsCoverageReads(DataSource source, Environment env) {
        String mode = env.getProperty("shipping.pilot.environment", "DISABLED");
        boolean enabled = Set.of("LOCAL", "TEST").contains(mode)
            && mode.equals(env.getProperty("identity.admin-dashboard.environment"))
            && "SANDBOX".equals(env.getProperty("customer.rollout"))
            && env.getProperty("identity.operations.enabled", Boolean.class, false)
            && env.getProperty("shipping.pilot.station-inventory-enabled", Boolean.class, false)
            && env.getProperty("merchant.network-coverage-write.enabled", Boolean.class, false)
            && !env.acceptsProfiles(Profiles.of("production", "prod"));
        return new JdbcOperationsCoverageReads(source, enabled, mode, "TEST".equals(mode)
            && env.getProperty("shipping.pilot.pickup-calendar-enabled", Boolean.class, false),
            TestOperationsCalendar.enabled(env));
    }
}
