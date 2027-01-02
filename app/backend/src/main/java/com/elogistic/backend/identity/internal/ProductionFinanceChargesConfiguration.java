package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.identity.api.finance.CashierAdmission;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** Staff endpoints are deny-only by default; enabling requires both explicit config and physical DB binding. */
@Configuration @Profile("customer") @Import(ProductionFinanceChargesWebConfiguration.class)
public class ProductionFinanceChargesConfiguration {
    static boolean enabled(Environment environment){
        String raw=environment.getProperty("identity.finance-charges.enabled","false");
        if(!Set.of("true","false").contains(raw))throw new IllegalStateException("FINANCE_CONFIGURATION_INVALID");
        if(raw.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
            ||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.finance-charges.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE"))
            ||!ProductionWorkforceConfiguration.enabled(environment)
            ||!environment.getProperty("identity.finance-charges.environment").equals(environment.getProperty("identity.admin-dashboard.environment")))throw new IllegalStateException("FINANCE_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    private static FinanceChargesAdmission.Failure invalid(){return new FinanceChargesAdmission.Failure(FinanceChargesAdmission.Code.SERVICE_UNAVAILABLE);}
    private static ProductionFinanceChargesComposition.Services disabled(){
        var admission=new FinanceChargesAdmission(){
            public <T>T execute(String token,UUID request,Function<Context,T> work){throw invalid();}
            public void requireCurrent(Context c){throw invalid();}
        };
        return new ProductionFinanceChargesComposition.Services(admission,()->{throw invalid();},ProductionFinanceChargesGuard.disabled(),null);
    }
    @Bean @DependsOnDatabaseInitialization
    ProductionFinanceChargesComposition.Services financeChargesServices(DataSource source,Environment environment){
        if(!enabled(environment))return disabled();
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();byte[] limiter=null;
        try {
            CustomerRuntimeRequirements.verify(source);var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass('identity.finance_charge_capability') IS NOT NULL AND to_regclass('identity.finance_charge_capability_receipt') IS NOT NULL AND to_regprocedure('identity.change_finance_charge_capability(uuid,uuid,bigint,uuid,text,uuid,jsonb)') IS NOT NULL AND to_regprocedure('identity.finance_staff_eligible(uuid)') IS NOT NULL",Boolean.class)))throw new IllegalStateException("FINANCE_SCHEMA_V57_REQUIRED");
            String current=environment.getRequiredProperty("identity.finance-charges.environment");
            java.util.function.BooleanSupplier available=()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_staff_environment_matches(?) AND identity.local_admin_environment_matches(?)",Boolean.class,current,current));
            if(!available.getAsBoolean())throw new IllegalStateException();
            Clock clock=Clock.systemUTC();var tokens=ProductionCustomerConfiguration.financeTokens(environment,clock);
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));
            encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            limiter=ProductionCustomerConfiguration.secret(environment.getRequiredProperty("customer.security.limiter-hmac"));
            for(byte[] key:verifiers.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            for(byte[] key:encryptors.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            return ProductionFinanceChargesComposition.create(source,tokens,protection,new JdbcIdentityRateLimiter(source,limiter),ProductionCustomerConfiguration.customerTransport(environment,clock),environment.getRequiredProperty("customer.security.origin"),current,clock,available,()->journalEnabled(environment),()->countEnabled(environment),()->openingEnabled(environment),()->closingEnabled(environment),()->holderEnabled(environment),
                    testRoute(environment, "finance.reconciliation.read.enabled"),
                    testRoute(environment, "finance.reconciliation.preview.enabled"),
                    testRoute(environment, "finance.reconciliation.close.enabled"),
                    testRoute(environment, "finance.settlement.preview.enabled"),
                    testRoute(environment, "finance.settlement.history.enabled"),
                    testRoute(environment, "finance.settlement.receipt.enabled"),
                    testRoute(environment, "finance.settlement.prepare.enabled"),
                    testRoute(environment, "finance.settlement.approve.enabled"),
                    testRoute(environment, "finance.settlement.payout.enabled"),
                    testRoute(environment, "finance.reconciliation.controls.enabled"),
                    testRoute(environment, "finance.reconciliation.review-evidence.enabled"),
                    testRoute(environment, "finance.freight.deduction-approval.enabled"),
                    testRoute(environment, "finance.reconciliation.resolution.enabled"),
                    () -> "true".equals(environment.getProperty("shipping.pilot.unified-cod-enabled"))
                            && testRoute(environment, "finance.reconciliation.corrections.enabled").getAsBoolean());
        }catch(Exception unavailable){throw new IllegalStateException("FINANCE_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));if(limiter!=null)Arrays.fill(limiter,(byte)0);}
    }
    // Keep the supplier live for the guard's transaction recheck, including after startup.
    static java.util.function.BooleanSupplier testRoute(Environment env, String property) {
        return () -> "true".equals(env.getProperty(property)) && cashierTest(env);
    }
    static boolean openingEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.cashier-opening-enabled")) && cashierTest(env);
    }
    static boolean closingEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.cashier-closing-enabled")) && cashierTest(env);
    }
    static boolean holderEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.remittance-holder-enabled")) && cashierTest(env);
    }
    static boolean countEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.cashier-count-enabled")) && cashierTest(env);
    }
    static boolean journalEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.cashier-journal-enabled"))
                && cashierTest(env);
    }
    private static boolean cashierTest(Environment env) {
        return Set.of(env.getActiveProfiles()).contains("test")
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.finance-charges.environment")) && enabled(env);
    }
    @Bean
    @Profile("identity & postgres & test & !production & !prod & !demo & !migration")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "shipping.pilot.cashier-journal-enabled", havingValue = "true")
    CashierAdmission.Journal cashierJournalAdmission(ProductionFinanceChargesComposition.Services services, Environment env) {
        if (!journalEnabled(env) || services.journal() == null)
            throw new IllegalStateException("CASHIER_JOURNAL_TEST_CONFIGURATION_REQUIRED");
        return services.journal();
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !demo & !migration")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "shipping.pilot.cashier-count-enabled", havingValue = "true")
    CashierAdmission.Count cashierCountAdmission(ProductionFinanceChargesComposition.Services services, Environment env) {
        if (!countEnabled(env) || services.count() == null)
            throw new IllegalStateException("CASHIER_COUNT_TEST_CONFIGURATION_REQUIRED");
        return services.count();
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !demo & !migration")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "shipping.pilot.cashier-opening-enabled", havingValue = "true")
    CashierAdmission.Opening cashierOpeningAdmission(ProductionFinanceChargesComposition.Services services, Environment env) {
        if (!openingEnabled(env) || services.opening() == null)
            throw new IllegalStateException("CASHIER_OPENING_TEST_CONFIGURATION_REQUIRED");
        return services.opening();
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !demo & !migration")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "shipping.pilot.cashier-closing-enabled", havingValue = "true")
    CashierAdmission.Closing cashierClosingAdmission(ProductionFinanceChargesComposition.Services services, Environment env) {
        if (!closingEnabled(env) || services.closing() == null)
            throw new IllegalStateException("CASHIER_CLOSING_TEST_CONFIGURATION_REQUIRED");
        return services.closing();
    }

    @Bean
    @Profile("identity & postgres & test & !production & !prod & !demo & !migration")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "shipping.pilot.remittance-holder-enabled", havingValue = "true")
    CashierAdmission.Holder cashierHolderAdmission(ProductionFinanceChargesComposition.Services services, Environment env) {
        if (!holderEnabled(env) || services.holder() == null)
            throw new IllegalStateException("CASHIER_HOLDER_TEST_CONFIGURATION_REQUIRED");
        return services.holder();
    }

    @Bean FinanceChargesAdmission financeChargesAdmission(ProductionFinanceChargesComposition.Services services){return services.admission();}
    @Bean @org.springframework.beans.factory.annotation.Qualifier("financeRequests") StaffRequestContext financeRequestContext(ProductionFinanceChargesComposition.Services services){return services.requests();}
    @Bean StaffDeliverySchedule financeDeliverySchedule(ProductionFinanceChargesComposition.Services services){return new StaffDeliverySchedule(services);}
    static final class StaffDeliverySchedule {
        private final ProductionFinanceChargesComposition.Services services;
        StaffDeliverySchedule(ProductionFinanceChargesComposition.Services services){this.services=services;}
        @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000) public void deliver(){
            if(services.delivery()==null)return;
            try{for(int batch=0;batch<10&&services.delivery().runOne();batch++){/* bounded transactions */}}
            catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(StaffDeliverySchedule.class).warn("FINANCE_DELIVERY_WORKER_UNAVAILABLE");}
        }
    }

}
