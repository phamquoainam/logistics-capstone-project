package com.elogistic.backend.finance.internal.infrastructure;

import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/** Explicit TEST composition only. No admission, HTTP endpoint, activation or automatic posting. */
@TestConfiguration(proxyBeanMethods = false)
public class SettlementTestConfiguration {
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcSettlementApproval.Charges charges;

    public SettlementTestConfiguration(Environment env, List<JdbcSettlementApproval.Charges> candidates) {
        if (!enabled(env) || candidates.size() != 1) throw new IllegalStateException("SETTLEMENT_TEST_UNAVAILABLE");
        charges = candidates.getFirst();
    }

    static boolean enabled(Environment env) {
        var profiles = Set.of(env.getActiveProfiles());
        return profiles.containsAll(Set.of("customer", "identity", "postgres"))
                && profiles.stream().noneMatch(p -> Set.of("production","prod","demo","migration")
                        .contains(p.toLowerCase(java.util.Locale.ROOT)))
                && "SANDBOX".equals(env.getProperty("customer.rollout"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.finance-charges.environment"))
                && "true".equals(env.getProperty("identity.finance-charges.enabled"))
                && "true".equals(env.getProperty("finance.settlement.payout.enabled"));
    }

    /** Explicit approved TEST simulator, selected by the fixture before refresh.
     * No HTTP choice and no posting until a separately authorized PAYOUT. */
    public static void installCreditSimulation(org.springframework.context.ConfigurableApplicationContext host) {
        var beans=host.getBeanFactory();
        if(host.isActive() || !enabled(host.getEnvironment())
                || !(beans.getSingleton("dataSource") instanceof DataSource)
                || beans.getBeanNamesForType(JdbcSimulatedPayoutReceipts.Mode.class,true,false).length!=0)
            throw new IllegalStateException("SETTLEMENT_TEST_UNAVAILABLE");
        beans.registerSingleton("eSimulatedCreditMode",JdbcSimulatedPayoutReceipts.Mode.CREDIT);
    }

    @Bean JdbcSimulatedPayoutReceipts simulatedPayoutReceipts(DataSource db, Environment env,
            JdbcSimulatedPayoutReceipts.Mode mode) {
        return new JdbcSimulatedPayoutReceipts(db, "TEST", ZONE, () -> enabled(env), mode, charges);
    }

    @Bean JdbcSettlementPeriod settlementPeriod(DataSource db) {
        return JdbcSettlementPeriod.withJournal(db, "TEST", ZONE,
                (resource, period) -> charges.current(resource, period, null, java.util.Optional.empty()));
    }

    @Bean JdbcSettlementApproval settlementApproval(DataSource db) {
        return new JdbcSettlementApproval(db, "TEST", ZONE, charges);
    }

    @Bean JdbcSettlementPayout settlementPayout(DataSource db, JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcSettlementPayout(db, "TEST", ZONE, charges, receipts);
    }

    @Bean JdbcSettlementHistory settlementHistory(DataSource db, JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcSettlementHistory(db, "TEST", ZONE, receipts);
    }

    @Bean JdbcMerchantStatementReads merchantStatementReads(DataSource db, JdbcSimulatedPayoutReceipts receipts) {
        return new JdbcMerchantStatementReads(db, "TEST", ZONE, receipts);
    }
}
