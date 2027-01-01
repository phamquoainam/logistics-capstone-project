package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcDestinationDeliveryFacts;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class DestinationDeliveryConfiguration {
    static boolean enabled(Environment env){
        return LinehaulReceivingConfiguration.enabled(env)
            &&env.getProperty("shipping.pilot.destination-delivery-read-enabled",Boolean.class,false);
    }
    @Bean DestinationDeliveryFacts destinationDeliveryFacts(DataSource source,Environment env){
        return new JdbcDestinationDeliveryFacts(source,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"),
                env.matchesProfiles("test & !prod & !production & !demo & !migration")
                        && env.getProperty("shipping.pilot.unified-cod-enabled",Boolean.class,false));
    }
}
