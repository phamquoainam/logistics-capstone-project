package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulPlanning;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class LinehaulPlanningConfiguration {
    static boolean enabled(Environment env){
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        return StationSortingConfiguration.enabled(env)
            &&env.getProperty("shipping.pilot.station-manifest-enabled",Boolean.class,false)
            &&env.getProperty("shipping.pilot.linehaul-planning-enabled",Boolean.class,false)
            &&env.getProperty("identity.courier-native.enabled",Boolean.class,false)
            &&mode.equals(env.getProperty("identity.courier-native.environment"))
            &&Set.of(env.getActiveProfiles()).contains("postgres");
    }
    @Bean LinehaulPlanning linehaulPlanning(DataSource source,Environment env){
        return new JdbcLinehaulPlanning(source,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
