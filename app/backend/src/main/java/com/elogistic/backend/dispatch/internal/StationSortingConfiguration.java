package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationNetworkRoutes;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationSorting;
import java.time.Clock;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration @Profile("customer & identity")
public class StationSortingConfiguration {
    static boolean enabled(Environment env) {
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        return Set.of("LOCAL","TEST").contains(mode)
            &&mode.equals(env.getProperty("identity.admin-dashboard.environment"))
            &&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&env.getProperty("identity.operations.enabled",Boolean.class,false)
            &&env.getProperty("shipping.pilot.station-inventory-enabled",Boolean.class,false)
            &&env.getProperty("merchant.network-coverage-write.enabled",Boolean.class,false)
            &&env.getProperty("shipping.pilot.station-sorting-enabled",Boolean.class,false)
            &&!env.acceptsProfiles(Profiles.of("production","prod"));
    }
    static boolean rerouteEnabled(Environment env){
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        return Set.of("LOCAL","TEST").contains(mode)
            &&mode.equals(env.getProperty("identity.admin-dashboard.environment"))
            &&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&env.getProperty("identity.operations.enabled",Boolean.class,false)
            &&env.getProperty("shipping.pilot.linehaul-reroute-enabled",Boolean.class,false)
            &&Set.of(env.getActiveProfiles()).contains("postgres")
            &&!env.acceptsProfiles(Profiles.of("production","prod"));
    }
    @Bean StationSorting stationSorting(DataSource source,Environment env) {
        return new JdbcStationSorting(source,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"));
    }
    @Bean StationNetworkRoutes stationNetworkRoutes(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock) {
        return new JdbcStationNetworkRoutes(source,clock,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"),rerouteEnabled(env));
    }
}
