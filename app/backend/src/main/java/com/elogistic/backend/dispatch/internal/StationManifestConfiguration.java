package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationManifest;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationManifest;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class StationManifestConfiguration {
    @Bean StationManifest stationManifest(DataSource source,Environment env){
        return new JdbcStationManifest(source,StationSortingConfiguration.enabled(env)
            &&env.getProperty("shipping.pilot.station-manifest-enabled",Boolean.class,false),env.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
