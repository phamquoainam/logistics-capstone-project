package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulReroutes;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulReroutes;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class LinehaulReroutesConfiguration {
    @Bean LinehaulReroutes linehaulReroutes(DataSource source,Environment env){
        return new JdbcLinehaulReroutes(source,StationSortingConfiguration.rerouteEnabled(env),
            env.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
