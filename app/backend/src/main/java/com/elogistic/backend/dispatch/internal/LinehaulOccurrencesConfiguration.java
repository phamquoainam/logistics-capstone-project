package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration
@Profile("customer & identity")
public class LinehaulOccurrencesConfiguration {
    static boolean enabled(Environment environment) {
        return LinehaulHandoverConfiguration.enabled(environment)
            && environment.getProperty("shipping.pilot.linehaul-source-enabled",Boolean.class,false);
    }
    static boolean lifecycleEnabled(Environment environment){
        return enabled(environment)&&LinehaulReceivingConfiguration.enabled(environment)
            && environment.getProperty("shipping.pilot.linehaul-lifecycle-source-enabled",Boolean.class,false);
    }
    @Bean LinehaulOccurrences linehaulOccurrences(DataSource source,Environment environment) {
        return new JdbcLinehaulOccurrences(source,enabled(environment),
            environment.getProperty("shipping.pilot.environment","DISABLED"),lifecycleEnabled(environment));
    }
}
