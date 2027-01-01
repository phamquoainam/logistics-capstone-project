package com.elogistic.backend.finance.internal.infrastructure;

import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("identity & customer & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = {"shipping.pilot.unified-cod-enabled", "finance.merchant-statements.enabled"}, havingValue = "true")
class StatementReadConfiguration {
    @Bean JdbcMerchantStatementReads unifiedStatementReads(DataSource db, JdbcSimulatedPayoutReceipts receipts,
            @Value("${shipping.pilot.environment:DISABLED}") String environment) {
        return new JdbcMerchantStatementReads(db, environment, ZoneId.of("Asia/Ho_Chi_Minh"), receipts, true);
    }
}
