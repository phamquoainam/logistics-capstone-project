package com.elogistic.backend.finance.internal;
import com.elogistic.backend.finance.api.PilotObligations;
import com.elogistic.backend.finance.internal.infrastructure.JdbcPilotObligations;
import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.internal.infrastructure.JdbcCourierCodPending;
import com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessCodBookings;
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
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-assignment-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierAssignments cashierAssignments(DataSource source, Environment env) {
        requireCashierTest(env);
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCashierAssignments(source, "TEST");
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-assignment-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierShiftDirectory cashierDirectory(DataSource source, Environment env) {
        requireCashierTest(env);
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCashierShiftDirectory(source, "TEST");
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-closing-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierClosings cashierClosings(DataSource source,
            com.elogistic.backend.finance.api.RemittanceDeliveryEvidence orders, Environment env,
            org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.finance.api.RemittanceHolders.Issuer> issuer) {
        requireCashierTest(env);
        var holder = "true".equals(env.getProperty("shipping.pilot.remittance-holder-enabled"))
                ? issuer.getObject() : null;
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCashierClosings(source, orders, "TEST", holder);
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.remittance-holder-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.RemittanceHolders courierHolderStatements(DataSource source, Environment env) {
        requireCashierTest(env);
        return com.elogistic.backend.finance.internal.infrastructure.JdbcRemittanceHolders.courier(source);
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.remittance-holder-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.RemittanceHolders cashierHolderStatements(DataSource source, Environment env) {
        requireCashierTest(env);
        return com.elogistic.backend.finance.internal.infrastructure.JdbcRemittanceHolders.cashier(source);
    }

    private static void requireCashierTest(Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_SHIFT_UNAVAILABLE");
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-opening-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierOpenings cashierOpenings(DataSource source, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_OPENING_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCashierOpenings(source, "TEST");
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-count-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierCounts cashierCounts(DataSource source,
            com.elogistic.backend.finance.api.RemittanceDeliveryEvidence orders, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_COUNT_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCashierCounts(
                source, orders, "TEST", env.getRequiredProperty("shipping.pilot.cashier-denomination-policy"));
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.cashier-journal-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CashierRemittanceReads cashierJournal(DataSource source, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("CASHIER_JOURNAL_UNAVAILABLE");
        return com.elogistic.backend.finance.internal.infrastructure.JdbcCashierRemittanceReads.testJournal(source);
    }

    @Bean
    @Profile("identity")
    @ConditionalOnProperty(name = "shipping.pilot.cod-dispatch-enabled", havingValue = "true")
    JdbcCourierCodPending codDispatchObligations(DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!Set.of("LOCAL", "TEST").contains(environment) || !"SANDBOX".equals(env.getProperty("customer.rollout"))
                || env.acceptsProfiles(Profiles.of("production", "prod"))) {
            throw new IllegalStateException("COD_DISPATCH_UNAVAILABLE");
        }
        return new JdbcCourierCodPending(source, environment);
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = "shipping.pilot.courier-remittance-history-enabled", havingValue = "true")
    com.elogistic.backend.finance.api.CourierRemittanceHistory courierRemittanceHistory(
            DataSource source, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("REMITTANCE_HISTORY_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcRemittanceRequests(source, "TEST");
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = {"shipping.pilot.courier-remittance-history-enabled",
            "shipping.pilot.courier-remittance-submission-enabled"}, havingValue = "true")
    com.elogistic.backend.finance.api.CourierRemittanceSubmissions courierRemittanceSubmissions(
            DataSource source, com.elogistic.backend.finance.api.RemittanceDeliveryEvidence orders, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("REMITTANCE_SUBMISSION_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCourierRemittanceSubmissions(
                source, orders, "TEST", env.getRequiredProperty("shipping.pilot.cashier-denomination-policy"));
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !migration & !demo")
    @ConditionalOnProperty(name = {"shipping.pilot.courier-remittance-history-enabled",
            "shipping.pilot.courier-remittance-submission-enabled", "shipping.pilot.courier-remittance-selection-enabled"},
            havingValue = "true")
    com.elogistic.backend.finance.api.CourierRemittanceSelections courierRemittanceSelections(
            DataSource source, com.elogistic.backend.finance.api.CourierRemittanceSubmissions submissions,
            Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("REMITTANCE_SELECTION_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCourierRemittanceSelections(
                source, "TEST", submissions);
    }

    @Bean com.elogistic.backend.finance.api.BusinessObligations businessObligations(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));return new com.elogistic.backend.finance.internal.infrastructure.JdbcBusinessObligations(source,clock,enabled);}
    @Bean PilotObligations pilotObligations(DataSource source,Environment env,@Qualifier("identityHttpClock")Clock clock){boolean enabled=Set.of("LOCAL","TEST").contains(env.getProperty("shipping.pilot.environment","DISABLED"))&&"SANDBOX".equals(env.getProperty("customer.rollout"))&&!env.acceptsProfiles(Profiles.of("production","prod"));return new JdbcPilotObligations(source,clock,enabled);}

    @Bean
    @Profile("identity & postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled"},
            havingValue = "true")
    com.elogistic.backend.finance.api.CourierCodCollections.OriginalReceipts originalCodReceipts(
            DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!Set.of("LOCAL", "TEST").contains(environment) || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_RECEIPT_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcOriginalCodReceipts(source, environment);
    }

    @Bean
    @Profile("identity & postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled",
            "shipping.pilot.cod-collection-enabled"}, havingValue = "true")
    com.elogistic.backend.finance.api.CourierCodCollections courierCodCollections(DataSource source, Environment env) {
        String environment = env.getRequiredProperty("shipping.pilot.environment");
        if (!Set.of("LOCAL", "TEST").contains(environment) || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        return new com.elogistic.backend.finance.internal.infrastructure.JdbcCourierCodCollections(source, environment);
    }

    /** Only the fresh Booking workflow can supply the one-use Orders proof. */
    @Bean
    @Profile("identity & postgres & !prod & !production & !migration & !demo")
    @ConditionalOnProperty(name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-booking-enabled"},
            havingValue = "true")
    BusinessObligations.CodBookings businessCodBookings(DataSource source, Environment settings,
            org.springframework.beans.factory.ObjectProvider<JdbcBusinessCodBookings.FreshCoverage> providers) {
        String mode = settings.getRequiredProperty("shipping.pilot.environment");
        if (!Set.of("LOCAL", "TEST").contains(mode) || !"SANDBOX".equals(settings.getProperty("customer.rollout")))
            throw new IllegalStateException("COD_POLICY_UNAVAILABLE");
        String required=settings.getProperty("shipping.pilot.cod-review-coverage-enabled","false");
        var issuers=providers.stream().limit(2).toList();
        boolean unified = "true".equals(settings.getProperty("shipping.pilot.unified-cod-enabled"));
        if (!unified && "false".equals(required) && issuers.isEmpty()) return new JdbcBusinessCodBookings(source,mode);
        if (!"true".equals(required) || !"TEST".equals(mode) || issuers.size()!=1)
            throw new IllegalStateException("COD_REVIEW_COVERAGE_REQUIRED");
        return new JdbcBusinessCodBookings(source,mode,java.util.Optional.of(issuers.getFirst()),unified);
    }
}
