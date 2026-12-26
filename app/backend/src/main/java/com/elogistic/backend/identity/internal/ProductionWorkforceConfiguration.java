package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.port.IdentityRateLimiter;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** Explicit accepted M0 opt-in; reuses the configured proof keys and existing purpose-specific delivery workers. */
@Configuration @Profile("customer & identity")
public class ProductionWorkforceConfiguration {
    static boolean enabled(Environment environment){
        String raw=environment.getProperty("identity.workforce-management.enabled","false");
        if(!Set.of("true","false").contains(raw))throw new IllegalStateException("WORKFORCE_CONFIGURATION_INVALID");
        if(raw.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());String current=environment.getProperty("identity.admin-dashboard.environment","DISABLED");
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))||!Set.of("LOCAL","TEST").contains(current)
            ||!"true".equals(environment.getProperty("identity.admin-dashboard.enabled"))||!"true".equals(environment.getProperty("server.ssl.enabled"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE"))
            ||!ProductionStaffConfiguration.enabled(environment)||!ProductionOperationsConfiguration.enabled(environment)||!ProductionCourierConfiguration.enabled(environment)
            ||!current.equals(environment.getProperty("identity.staff.environment"))||!current.equals(environment.getProperty("identity.operations.environment"))||!current.equals(environment.getProperty("identity.courier-native.environment")))throw new IllegalStateException("WORKFORCE_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    static boolean receivingGrants(Environment environment) {
        String raw = environment.getProperty("identity.workforce-management.pickup-receiving-enabled", "false");
        if ("false".equals(raw)) return false;
        if (!"true".equals(raw) || !enabled(environment) || !ProductionOperationsConfiguration.pickupReceiving(environment))
            throw new IllegalStateException("WORKFORCE_PICKUP_CONFIGURATION_INVALID");
        return true;
    }
    static boolean exceptionGrants(Environment environment) {
        String raw=environment.getProperty("identity.workforce-management.exceptions-enabled","false");
        if("false".equals(raw))return false;
        if(!"true".equals(raw)||!enabled(environment)||!environment.matchesProfiles("test")
                ||!"true".equals(environment.getProperty("identity.cashier-roster.enabled"))
                ||!"TEST".equals(environment.getProperty("identity.admin-dashboard.environment"))
                ||!"TEST".equals(environment.getProperty("shipping.pilot.environment")))
            throw new IllegalStateException("WORKFORCE_EXCEPTIONS_TEST_ONLY");
        return true;
    }
    static boolean returnGrants(Environment environment) {
        if(!ProductionOperationsConfiguration.deliveryException(environment,"shipping.pilot.return-handover-enabled").getAsBoolean())return false;
        if(!exceptionGrants(environment))throw new IllegalStateException("WORKFORCE_RETURN_TEST_ONLY");
        return true;
    }
    record Services(StaffAdministration authority,WorkforceCommands commands,WorkforceQueries queries,ProductionWorkforceHttp http){}
    @Bean @DependsOnDatabaseInitialization
    Services workforceServices(DataSource source,Environment environment,ProductionAccessAdmission requests,@Qualifier("identityHttpClock")Clock clock,IdentityRateLimiter limiter){
        boolean receiving = receivingGrants(environment);
        boolean exceptions = exceptionGrants(environment);
        boolean returnHandover = returnGrants(environment);
        if(!enabled(environment))return new Services(null,null,null,ProductionWorkforceHttp.disabled());
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();
        try{
            CustomerRuntimeRequirements.verify(source);String current=environment.getRequiredProperty("identity.admin-dashboard.environment");var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            if(jdbc.queryForObject("SELECT identity.workforce_realm(?)",UUID.class,current)==null)throw new IllegalStateException();
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            var authority=new JdbcStaffAdministration(source,requests,clock,current,requests::currentRequestId);
            java.util.function.BooleanSupplier financeEnabled=()->ProductionFinanceChargesConfiguration.enabled(environment);
            boolean cashier=environment.getProperty("identity.cashier-roster.enabled",Boolean.class,false);
            if(cashier&&(!Set.of(environment.getActiveProfiles()).contains("test")||!"TEST".equals(current)
                    ||!financeEnabled.getAsBoolean()))throw new IllegalStateException("CASHIER_ROSTER_TEST_ONLY");
            boolean pickup=environment.getProperty("shipping.pilot.pickup-assignment-enabled",Boolean.class,false);
            boolean cod=environment.getProperty("shipping.pilot.business-cod-enabled",Boolean.class,false);
            var commands=cashier?JdbcWorkforceCommands.forCashierRuntime(source,authority,protection,financeEnabled,receiving,pickup,cod,exceptions,returnHandover)
                    :new JdbcWorkforceCommands(source,authority,protection,financeEnabled,receiving,pickup,cod);
            var queries=new JdbcWorkforceQueries(source,authority);
            var finance=new ProductionFinanceCapabilitiesHttp(authority,new JdbcFinanceChargeCapabilities(source,authority),financeEnabled);
            return new Services(authority,commands,queries,new ProductionWorkforceHttp(authority,commands,queries,limiter,finance));
        }catch(RuntimeException invalid){throw new IllegalStateException("WORKFORCE_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));}
    }
    @Bean ProductionWorkforceHttp workforceHttp(Services services){return services.http();}
    @Bean @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="identity.workforce-management.enabled",havingValue="true")
    StaffAdministration workforceAdministration(Services services){return Objects.requireNonNull(services.authority());}
    @Bean @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="identity.workforce-management.enabled",havingValue="true")
    WorkforceCommands workforceCommands(Services services){return Objects.requireNonNull(services.commands());}
    @Bean @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="identity.workforce-management.enabled",havingValue="true")
    WorkforceQueries workforceQueries(Services services){return Objects.requireNonNull(services.queries());}
}
