package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackQueue;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** The joined TEST host must provide its real Station issuer and Orders reader.
 * An incomplete host must fail startup rather than display an empty queue. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.station-handback-enabled", havingValue = "true")
public class StationHandbackConfiguration {
    @Bean
    StationHandbackInbox stationHandbackInbox(DataSource source, Environment environment,
            HandbackRequestReads orders, JdbcStationHandbackQueue.Admission issuer) {
        if (!current(environment)) throw new IllegalStateException("HANDBACK_CONFIGURATION_INVALID");
        return new JdbcStationHandbackQueue(source, () -> current(environment), orders).bind(issuer);
    }

    static boolean current(Environment env) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                && profiles.stream().noneMatch(p -> Set.of("production", "prod", "demo", "migration")
                        .contains(p.toLowerCase(Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment"))
                && "true".equals(env.getProperty("identity.operations.enabled"))
                && "true".equals(env.getProperty("shipping.pilot.station-handback-enabled"));
    }
}
