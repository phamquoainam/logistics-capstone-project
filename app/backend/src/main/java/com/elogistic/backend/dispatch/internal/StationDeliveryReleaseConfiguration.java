package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationDeliveryRelease;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Shared implementation, separately accepted environment/policy activation. */
@Configuration @Profile("customer & identity")
public class StationDeliveryReleaseConfiguration {
    private static boolean enabled(Environment env,String environment) {
        if(!env.getProperty("shipping.pilot.station-delivery-release-enabled",Boolean.class,false))return false;
        if(!Set.of("LOCAL","TEST").contains(environment)||!environment.equals(env.getProperty("shipping.pilot.environment","DISABLED"))
            ||env.acceptsProfiles(Profiles.of("production","prod"))||!"SANDBOX".equals(env.getProperty("customer.rollout"))
            ||!"M4-STATION-DELIVERY-RELEASE-LOCAL-20261206".equals(env.getProperty("shipping.pilot.station-delivery-release-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.station-delivery-release-policy-version"))
            ||!env.getProperty("shipping.pilot.delivery-assignments-enabled",Boolean.class,false)
            ||!"M4-DELIVERY-ASSIGNMENT-LOCAL-20261206".equals(env.getProperty("shipping.pilot.delivery-assignments-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.delivery-assignments-policy-version"))
            ||!env.getProperty("shipping.pilot.current-delivery-facts-enabled",Boolean.class,false)
            ||!"M4-CURRENT-DELIVERY-FACTS-20261206".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.current-delivery-facts-policy-version"))
            ||!env.getProperty("shipping.pilot.delivery-restrictions-enabled",Boolean.class,false)
            ||!"M3-OPS09A-LOCAL-20261204".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-reference"))
            ||!"1".equals(env.getProperty("shipping.pilot.delivery-restrictions-policy-version")))throw new IllegalStateException("STATION_RELEASE_POLICY_UNAVAILABLE");
        return true;
    }
    @Bean JdbcStationDeliveryRelease stationDeliveryRelease(DataSource source,Environment env) {
        String environment=env.getProperty("shipping.pilot.environment","DISABLED");enabled(env,environment);
        return new JdbcStationDeliveryRelease(source,environment,()->enabled(env,environment));
    }
}
