package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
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
@Configuration @Profile("customer") @Import(ProductionOperationsWebConfiguration.class)
public class ProductionOperationsConfiguration {
    static boolean enabled(Environment environment){
        String raw=environment.getProperty("identity.operations.enabled","false");
        if(!Set.of("true","false").contains(raw))throw new IllegalStateException("STAFF_CONFIGURATION_INVALID");
        if(raw.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
            ||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.operations.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("STAFF_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    static boolean stationCounterEnabled(Environment env) {
        return "true".equals(env.getProperty("shipping.pilot.station-counter-enabled"))
                && Set.of(env.getActiveProfiles()).contains("test")
                && "TEST".equals(env.getProperty("identity.operations.environment"))
                && "TEST".equals(env.getProperty("shipping.pilot.environment")) && enabled(env);
    }
    static boolean pickupReceiving(Environment environment) {
        if (!"true".equals(environment.getProperty("shipping.pilot.pickup-receiving-enabled"))) return false;
        if (!enabled(environment) || !"true".equals(environment.getProperty("shipping.pilot.pickup-enabled"))
            || !environment.getRequiredProperty("identity.operations.environment").equals(environment.getProperty("shipping.pilot.environment"))
            || environment.getProperty("shipping.pilot.pickup-policy-version", "").isBlank())
            throw new IllegalStateException("PICKUP_RECEIVING_CONFIGURATION_INVALID");
        return true;
    }
    static java.util.function.BooleanSupplier pickupAssignment(Environment env) {
        String flag = "shipping.pilot.pickup-assignment-enabled";
        String raw = env.getProperty(flag, "false");
        if ("false".equals(raw)) return () -> false;
        String mode = env.getProperty("shipping.pilot.environment", "");
        String policy = env.getProperty("shipping.pilot.pickup-policy-version", "");
        java.util.function.BooleanSupplier current = () -> "true".equals(env.getProperty(flag))
                && enabled(env) && "true".equals(env.getProperty("shipping.pilot.pickup-enabled"))
                && mode.equals(env.getProperty("shipping.pilot.environment"))
                && mode.equals(env.getProperty("identity.operations.environment"))
                && mode.equals(env.getProperty("identity.admin-dashboard.environment"))
                && !policy.isBlank() && policy.length() <= 64 && policy.equals(policy.strip())
                && policy.equals(env.getProperty("shipping.pilot.pickup-policy-version"));
        if (!current.getAsBoolean()) throw new IllegalStateException("PICKUP_ASSIGNMENT_CONFIGURATION_INVALID");
        return current;
    }
    static java.util.function.BooleanSupplier pickupReassignment(Environment env, java.util.function.BooleanSupplier assignment) {
        String flag = "shipping.pilot.pickup-reassignment-enabled";
        String raw = env.getProperty(flag, "false");
        if ("false".equals(raw)) return () -> false;
        if (!"true".equals(raw) || !assignment.getAsBoolean())
            throw new IllegalStateException("PICKUP_REASSIGNMENT_CONFIGURATION_INVALID");
        return () -> "true".equals(env.getProperty(flag)) && assignment.getAsBoolean();
    }
    private static IdentityCommandFailure invalid(){return new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);}
    static java.util.function.BooleanSupplier cashierAssignment(Environment env) {
        return () -> "true".equals(env.getProperty("shipping.pilot.cashier-assignment-enabled"))
                && Set.of(env.getActiveProfiles()).contains("test")
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment")) && enabled(env);
    }
    static java.util.function.BooleanSupplier deliveryException(Environment env,String flag) {
        if(!Set.of("shipping.pilot.dispatcher-reattempt-enabled","shipping.pilot.station-handback-enabled","shipping.pilot.return-handover-enabled").contains(flag))
            throw new IllegalArgumentException("DELIVERY_EXCEPTION_CONFIGURATION_INVALID");
        String raw=env.getProperty(flag,"false");
        if("false".equals(raw))return ()->false;
        java.util.function.BooleanSupplier current=()->"true".equals(env.getProperty(flag))
                && "true".equals(env.getProperty("shipping.pilot.courier-failure-enabled"))
                && Set.of(env.getActiveProfiles()).contains("test")
                && "TEST".equals(env.getProperty("shipping.pilot.environment"))
                && "TEST".equals(env.getProperty("identity.operations.environment")) && enabled(env);
        if(!"true".equals(raw) || !current.getAsBoolean())
            throw new IllegalStateException("DELIVERY_EXCEPTION_CONFIGURATION_INVALID");
        return current;
    }
    private static ProductionOperationsComposition.Services disabled(){
        var admission=new OperationalStaffAdmission(){
            public <T>T execute(String token,UUID request,Function<Context,T> work){throw invalid();}
            public void requireCurrent(Context c){throw invalid();}public void meaningfulAction(Context c){throw invalid();}
        };
        return new ProductionOperationsComposition.Services(admission,()->{throw invalid();},ProductionOperationalGuard.disabled(),null);
    }
    @Bean @DependsOnDatabaseInitialization
    ProductionOperationsComposition.Services operationsServices(DataSource source,Environment environment){
        boolean receiving = pickupReceiving(environment);
        var assignment = pickupAssignment(environment);
        var reassignment = pickupReassignment(environment, assignment);
        if(!enabled(environment))return disabled();
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();byte[] limiter=null;
        try {
            CustomerRuntimeRequirements.verify(source);var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            String current=environment.getRequiredProperty("identity.operations.environment");
            java.util.function.BooleanSupplier available=()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_staff_environment_matches(?)",Boolean.class,current));
            if(!available.getAsBoolean())throw new IllegalStateException();
            Clock clock=Clock.systemUTC();var tokens=ProductionCustomerConfiguration.operationsTokens(environment,clock);
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));
            encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            limiter=ProductionCustomerConfiguration.secret(environment.getRequiredProperty("customer.security.limiter-hmac"));
            for(byte[] key:verifiers.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            for(byte[] key:encryptors.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            return ProductionOperationsComposition.create(source,tokens,protection,new JdbcIdentityRateLimiter(source,limiter),ProductionCustomerConfiguration.customerTransport(environment,clock),environment.getRequiredProperty("customer.security.origin"),current,clock,available,receiving,assignment,reassignment,cashierAssignment(environment),
                    deliveryException(environment,"shipping.pilot.dispatcher-reattempt-enabled"),
                    deliveryException(environment,"shipping.pilot.station-handback-enabled"),
                    deliveryException(environment,"shipping.pilot.return-handover-enabled"), stationCounterEnabled(environment));
        }catch(Exception unavailable){throw new IllegalStateException("STAFF_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));if(limiter!=null)Arrays.fill(limiter,(byte)0);}
    }
    @Bean OperationalStaffAdmission operationalStaffAdmission(ProductionOperationsComposition.Services services){return services.admission();}
    @Bean @org.springframework.beans.factory.annotation.Qualifier("operationsRequests") StaffRequestContext operationsRequestContext(ProductionOperationsComposition.Services services){return services.requests();}
    @Bean StaffDeliverySchedule operationsDeliverySchedule(ProductionOperationsComposition.Services services){return new StaffDeliverySchedule(services);}
    static final class StaffDeliverySchedule {
        private final ProductionOperationsComposition.Services services;
        StaffDeliverySchedule(ProductionOperationsComposition.Services services){this.services=services;}
        @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000) public void deliver(){
            if(services.delivery()==null)return;
            try{for(int batch=0;batch<10&&services.delivery().runOne();batch++){/* bounded transactions */}}
            catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(StaffDeliverySchedule.class).warn("STAFF_DELIVERY_WORKER_UNAVAILABLE");}
        }
    }

}
