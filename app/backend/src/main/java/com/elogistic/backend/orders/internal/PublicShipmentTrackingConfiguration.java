package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPublicShipmentTracking;
import javax.sql.DataSource;
import java.util.Set;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;

@Configuration @Profile("customer")
public class PublicShipmentTrackingConfiguration {
    @Bean PublicShipmentTracking publicShipmentTracking(DataSource source,PilotHandling handling,Environment env){
        boolean enabled=env.getProperty("shipping.pilot.public-tracking-enabled",Boolean.class,false)
            && Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))
            && "SANDBOX".equals(env.getProperty("customer.rollout"))
            && !env.acceptsProfiles(Profiles.of("prod","production"));
        return new JdbcPublicShipmentTracking(source,handling,enabled);
    }
}
