package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelRoutingReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcStationParcelRoutingReads;
import com.elogistic.backend.pricing.api.HistoricalTariffServices;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Compose the existing owner adapter; Workflow consumes only the public routing port. */
@Configuration @Profile("customer & identity")
public class StationParcelRoutingConfiguration {
    @Bean public StationParcelRoutingReads stationParcelRoutingReads(DataSource source,
            StationParcelReads parcels, HistoricalTariffServices tariffs, Environment env) {
        String mode = env.getProperty("shipping.pilot.environment", "DISABLED");
        boolean sandbox = Set.of("LOCAL", "TEST").contains(mode)
            && mode.equals(env.getProperty("identity.admin-dashboard.environment"))
            && "SANDBOX".equals(env.getProperty("customer.rollout"))
            && env.getProperty("identity.operations.enabled", Boolean.class, false)
            && !env.acceptsProfiles(Profiles.of("production", "prod"));
        boolean enabled = sandbox
            && env.getProperty("shipping.pilot.station-inventory-enabled", Boolean.class, false)
            && env.getProperty("shipping.pilot.station-sorting-enabled", Boolean.class, false);
        boolean tripEnabled = sandbox && env.getProperty("shipping.pilot.linehaul-reroute-enabled", Boolean.class, false);
        return new JdbcStationParcelRoutingReads(source, parcels, tariffs, enabled, tripEnabled);
    }
}
