package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.LinehaulTransport;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulTransport;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration @Profile("customer & identity")
public class LinehaulTransportConfiguration {
    static boolean enabled(Environment env){return LinehaulHandoverConfiguration.enabled(env)&&env.getProperty("shipping.pilot.linehaul-transport-enabled",Boolean.class,false);}
    @Bean LinehaulTransport linehaulTransport(DataSource source,Environment env){return new JdbcLinehaulTransport(source,enabled(env),env.getProperty("shipping.pilot.environment","DISABLED"));}
}
