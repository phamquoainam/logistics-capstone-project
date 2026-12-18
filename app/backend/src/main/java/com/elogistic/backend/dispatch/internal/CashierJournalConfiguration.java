package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.dispatch.api.CashierShiftStations;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import java.util.Locale;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
public class CashierJournalConfiguration {
    /** One Station issuer, even when both isolated Cashier features are enabled. */
    static class Enabled implements Condition {
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return selected(context.getEnvironment());
        }
    }
    private static boolean selected(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.cashier-journal-enabled"))
                || "true".equals(env.getProperty("shipping.pilot.cashier-count-enabled"))
                || "true".equals(env.getProperty("shipping.pilot.cashier-closing-enabled"));
    }

    @Bean
    @Conditional(Enabled.class)
    RemittanceStations remittanceStations(DataSource source, Environment env) {
        return JdbcStationReceivingScope.remittanceStations(source, () -> isolated(env) && selected(env));
    }

    @Bean
    @ConditionalOnProperty(name = "shipping.pilot.cashier-opening-enabled", havingValue = "true")
    CashierShiftStations cashierOpeningStations(DataSource source, Environment env) {
        return JdbcStationReceivingScope.cashierShiftStations(source, () -> isolated(env)
                && "true".equals(env.getProperty("shipping.pilot.cashier-opening-enabled")));
    }

    private static boolean isolated(Environment env) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres", "test"))
                && profiles.stream().noneMatch(p -> Set.of("production","prod","demo","migration")
                    .contains(p.toLowerCase(Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.finance-charges.environment"))
                && "true".equals(env.getProperty("identity.finance-charges.enabled"));
    }
}
