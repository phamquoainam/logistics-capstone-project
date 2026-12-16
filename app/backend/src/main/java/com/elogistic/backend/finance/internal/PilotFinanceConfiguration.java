package com.elogistic.backend.finance.internal;
import com.elogistic.backend.finance.api.PilotObligations;
import com.elogistic.backend.finance.internal.infrastructure.JdbcPilotObligations;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCourierCodPending;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.time.Clock;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
@Configuration @Profile("customer")
public class PilotFinanceConfiguration {
    @Bean
    @Profile("identity")
    @ConditionalOnProperty(name = "shipping.pilot.cod-dispatch-enabled", havingValue = "true")
    BusinessObligations.CodDispatch codDispatchObligations(DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!Set.of("LOCAL", "TEST").contains(environment) || !"SANDBOX".equals(env.getProperty("customer.rollout"))
                || env.acceptsProfiles(Profiles.of("production", "prod"))) {
            throw new IllegalStateException("COD_DISPATCH_UNAVAILABLE");
        }
        return new JdbcCourierCodPending(source, environment);
    }

    @Bean com.elogistic.backend.finance.api.BusinessObligations businessObligations(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));return new com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessObligations(source,clock,enabled);}
    @Bean PilotObligations pilotObligations(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));return new JdbcPilotObligations(source,clock,enabled);}
}
