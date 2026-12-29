package com.elogistic.backend.finance.internal;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.finance.internal.infrastructure.JdbcFinanceChargeReads;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration @Profile("customer")
public class FinanceChargeReadConfiguration {
    @Bean FinanceChargeReads financeChargeReads(DataSource source, Environment env,
            org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.finance.internal.infrastructure.JdbcSettlementHistory> history) {
        String target = env.getProperty("shipping.pilot.environment", "DISABLED");
        boolean enabled = env.getProperty("identity.finance-charges.enabled", Boolean.class, false)
            && Set.of("LOCAL", "TEST").contains(target) && target.equals(env.getProperty("identity.staff.environment"))
            && "SANDBOX".equals(env.getProperty("customer.rollout")) && !env.acceptsProfiles(Profiles.of("prod", "production"));
        return new JdbcFinanceChargeReads(source, enabled, enabled && "TEST".equals(target) ? history.getIfAvailable() : null);
    }
}
