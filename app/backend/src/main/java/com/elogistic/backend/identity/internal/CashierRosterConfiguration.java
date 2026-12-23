package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.finance.CashierShiftPeople;
import com.elogistic.backend.identity.internal.infrastructure.FileCashierShiftPeople;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Default-off accepted persistent synthetic source; no Production activation or IAM side effects. */
@Configuration(proxyBeanMethods=false)
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name="identity.cashier-roster.enabled",havingValue="true")
public class CashierRosterConfiguration {
    @Bean
    CashierShiftPeople.Directory cashierShiftPeople(DataSource source, Environment environment) {
        if (!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout")))
            throw new IllegalStateException("CASHIER_ROSTER_TEST_ONLY");
        try {
            return new FileCashierShiftPeople(source,
                    Path.of(environment.getRequiredProperty("identity.cashier-roster.file")),
                    environment.getRequiredProperty("identity.cashier-roster.sha256"));
        } catch (RuntimeException unavailable) {
            throw new IllegalStateException("CASHIER_ROSTER_UNAVAILABLE");
        }
    }
}
