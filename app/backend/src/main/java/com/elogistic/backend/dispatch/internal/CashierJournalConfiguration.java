package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.cashier-journal-enabled", havingValue = "true")
public class CashierJournalConfiguration {
    @Bean
    RemittanceStations remittanceStations(DataSource source, Environment env) {
        return JdbcStationReceivingScope.remittanceStations(source, () -> {
            var profiles = Set.of(env.getActiveProfiles());
            return profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                    && profiles.stream().noneMatch(p -> Set.of("production","prod","demo","migration")
                        .contains(p.toLowerCase(Locale.ROOT)))
                    && "SANDBOX".equals(env.getProperty("customer.rollout"))
                    && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                    && "TEST".equals(env.getProperty("identity.finance-charges.environment"))
                    && "true".equals(env.getProperty("identity.finance-charges.enabled"))
                    && "true".equals(env.getProperty("shipping.pilot.cashier-journal-enabled"));
        });
    }
}
