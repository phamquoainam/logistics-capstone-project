package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulReceiving;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulReceiving;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class LinehaulReceivingConfiguration {
    static boolean enabled(Environment env) {
        return LinehaulTransportConfiguration.enabled(env)
            && env.getProperty("shipping.pilot.linehaul-receiving-enabled",Boolean.class,false);
    }
    @Bean LinehaulReceiving linehaulReceiving(DataSource source,Environment env) {
        return new JdbcLinehaulReceiving(source,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"));
    }
}
