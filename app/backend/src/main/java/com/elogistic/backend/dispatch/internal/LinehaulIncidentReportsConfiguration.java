package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import com.elogistic.backend.dispatch.api.LinehaulIncidentHandling;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulIncidentHandling;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulIncidentReports;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class LinehaulIncidentReportsConfiguration {
    static boolean enabled(Environment env){
        return LinehaulPlanningConfiguration.enabled(env)
            &&env.getProperty("shipping.pilot.linehaul-incident-reports-enabled",Boolean.class,false);
    }
    static boolean handlingEnabled(Environment env){return enabled(env)&&env.getProperty("shipping.pilot.linehaul-incident-handling-enabled",Boolean.class,false);}
    @Bean LinehaulIncidentHandling linehaulIncidentHandling(DataSource source,Environment env){
        String original=env.getProperty("shipping.pilot.environment","DISABLED");
        return new JdbcLinehaulIncidentHandling(source,()->handlingEnabled(env)&&Objects.equals(original,env.getProperty("shipping.pilot.environment","DISABLED")),original);
    }
    @Bean LinehaulIncidentReports linehaulIncidentReports(DataSource source,Environment env){
        String original=env.getProperty("shipping.pilot.environment","DISABLED");
        return new JdbcLinehaulIncidentReports(source,()->enabled(env)&&Objects.equals(original,env.getProperty("shipping.pilot.environment","DISABLED")),()->handlingEnabled(env),original);
    }
}
