package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulHandover;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration
@Profile("customer & identity")
public class LinehaulHandoverConfiguration {
    static boolean enabled(Environment environment) {
        return LinehaulPlanningConfiguration.enabled(environment)
            && environment.getProperty("shipping.pilot.linehaul-handover-enabled",Boolean.class,false);
    }
    @Bean LinehaulHandover linehaulHandover(DataSource source,Environment environment) {
        return new JdbcLinehaulHandover(source,enabled(environment),environment.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
