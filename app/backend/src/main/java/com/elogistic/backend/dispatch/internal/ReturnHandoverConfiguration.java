package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcReturnHandovers;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** No migration, grant or recipient mandate is installed by enabling this binding. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public class ReturnHandoverConfiguration {
    @Bean java.util.function.BiFunction<com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess,
            java.util.UUID,com.elogistic.backend.dispatch.api.StationHandbackReads> returnStationReads(
                    DataSource source,Environment environment) {
        if(!current(environment))throw new IllegalStateException("RETURN_HANDOVER_CONFIGURATION_INVALID");
        return (actor,site)->com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackRecovery
                .currentReturns(source,()->current(environment),actor,site);
    }
    @Bean ReturnHandovers returnHandovers(DataSource source,Environment environment) {
        if(!current(environment))throw new IllegalStateException("RETURN_HANDOVER_CONFIGURATION_INVALID");
        return new JdbcReturnHandovers(source,"TEST",()->current(environment));
    }
    static boolean current(Environment env) {
        var profiles=Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer","identity","postgres","test"))
                && profiles.stream().noneMatch(p->Set.of("prod","production","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment"))
                && "true".equals(env.getProperty("identity.operations.enabled"))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && "true".equals(env.getProperty("shipping.pilot.return-handover-enabled"));
    }
}
