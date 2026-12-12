package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences;
import javax.sql.DataSource;
import java.util.Set;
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
    static boolean routingEnabled(Environment env){
        String mode=env.getProperty("shipping.pilot.environment","DISABLED");
        var profiles=Set.of(env.getActiveProfiles());
        return Set.of("LOCAL","TEST").contains(mode)
            &&mode.equals(env.getProperty("identity.admin-dashboard.environment"))
            &&"SANDBOX".equals(env.getProperty("customer.rollout"))
            &&profiles.containsAll(Set.of("customer","identity","postgres"))
            &&!profiles.contains("prod")&&!profiles.contains("production")
            &&env.getProperty("shipping.pilot.linehaul-routing-source-enabled",Boolean.class,false);
    }
    @Bean LinehaulOccurrences linehaulOccurrences(DataSource source,Environment environment) {
        return new JdbcLinehaulOccurrences(source,enabled(environment),
            environment.getProperty("shipping.pilot.environment","DISABLED"),lifecycleEnabled(environment),routingEnabled(environment));
    }
}
