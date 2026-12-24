package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/** Station evidence for original COD receipt lookup. Never grants collection or delivery authority. */
@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.cod-recovery-enabled", havingValue = "true")
public class CodStationConfiguration {
    private static final String PILOT = "shipping.pilot.";

    @Bean
    CourierSites.CodStations codStations(DataSource source, Environment env,
                                         @Qualifier("identityHttpClock") Clock clock) {
        var binding = Binding.from(env);
        if (!binding.current(env, clock)) throw new IllegalStateException("COD_STATION_CONFIGURATION_INVALID");
        // The JDBC gate repeats this check on the original connection up to beforeCommit.
        return JdbcStationReceivingScope.codStations(source, binding.mode(), () -> binding.current(env, clock));
    }

    record Binding(String mode, Instant from, Instant until) {
        Binding {
            // Match the exact microsecond boundaries of persisted COD quotes.
            if (from.getNano() % 1_000 != 0 || until.getNano() % 1_000 != 0)
                throw new IllegalStateException("COD_STATION_CONFIGURATION_INVALID");
        }

        static Binding from(Environment env) {
            try {
                return new Binding(env.getProperty(PILOT + "environment", ""),
                        Instant.parse(env.getProperty(PILOT + "cod-policy-from", "")),
                        Instant.parse(env.getProperty(PILOT + "cod-policy-until", "")));
            } catch (DateTimeParseException invalid) {
                throw new IllegalStateException("COD_STATION_CONFIGURATION_INVALID");
            }
        }

        private boolean unchanged(Environment env) {
            try {
                return equals(from(env));
            } catch (IllegalStateException invalid) {
                return false;
            }
        }

        boolean current(Environment env, Clock clock) {
            var profiles = Set.of(env.getActiveProfiles());
            var now = clock.instant();
            return profiles.containsAll(Set.of("customer", "identity", "postgres"))
                    && profiles.stream().noneMatch(p -> Set.of("prod", "production", "demo", "migration")
                            .contains(p.toLowerCase(Locale.ROOT)))
                    && Set.of("LOCAL", "TEST").contains(mode)
                    && unchanged(env)
                    && "SANDBOX".equals(env.getProperty("customer.rollout"))
                    && "true".equals(env.getProperty("identity.courier-native.enabled"))
                    && mode.equals(env.getProperty("identity.courier-native.environment"))
                    && "NONE".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", "NONE"))
                    && "true".equals(env.getProperty(PILOT + "cod-recovery-enabled"))
                    && "BUSINESS_COD_CASH_V1".equals(env.getProperty(PILOT + "cod-policy-reference"))
                    && !now.isBefore(from) && now.isBefore(until);
        }
    }
}
