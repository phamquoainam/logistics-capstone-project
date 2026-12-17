package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import com.elogistic.backend.identity.internal.domain.IdentitySession;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** Native Courier remains unavailable unless every accepted LOCAL/TEST gate is explicit. */
@Configuration @Profile("customer") @Import(ProductionCourierWebConfiguration.class)
public class ProductionCourierConfiguration {
    static boolean enabled(Environment environment){
        String raw=environment.getProperty("identity.courier-native.enabled","false");
        if(!Set.of("true","false").contains(raw))throw new IllegalStateException("COURIER_CONFIGURATION_INVALID");
        if(raw.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
                ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
                ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
                ||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.courier-native.environment","DISABLED"))
                ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE")))
            throw new IllegalStateException("COURIER_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    public static final List<String> AUTH_ONLY_DISABLED_FEATURES = List.of("support.tickets.enabled", "support.tickets.organization-enabled", "business.team.enabled", "business.workspace.enabled", "identity.operations.enabled",
                "identity.admin-dashboard.enabled", "dispatch.network-write.enabled", "merchant.network-coverage-write.enabled",
                "shipping.pilot.enabled", "shipping.pilot.station-inventory-enabled", "shipping.pilot.station-sorting-enabled", "shipping.pilot.station-manifest-enabled",
                "shipping.pilot.linehaul-planning-enabled", "shipping.pilot.linehaul-handover-enabled", "shipping.pilot.linehaul-transport-enabled", "shipping.pilot.linehaul-incident-reports-enabled");

    // No arbitrary timeouts in configuration. Only the isolated auth-only launcher opts in.
    static Duration sessionLifetime(Environment environment) {
        var profiles = Set.of(environment.getActiveProfiles());
        if (!profiles.contains("courier-auth-only-expiry")) return IdentitySession.ABSOLUTE;
        if (!enabled(environment)
                || !profiles.equals(Set.of("customer","identity","postgres","courier-auth-only-expiry"))
                || !"TEST".equals(environment.getProperty("identity.courier-native.environment"))
                || !"127.0.0.1".equals(environment.getProperty("server.address"))
                || !"true".equals(environment.getProperty("server.ssl.enabled"))
                || AUTH_ONLY_DISABLED_FEATURES.stream().anyMatch(key -> !"false".equals(environment.getProperty(key))))
            throw new IllegalStateException("COURIER_AUTH_ONLY_TEST_REQUIRED");
        return Duration.ofSeconds(120);
    }
    private static IllegalStateException unavailable(){return new IllegalStateException("COURIER_UNAVAILABLE");}
    private static ProductionCourierComposition.Services disabled(){
        var admission=new CourierAdmission(){
            public <T>T execute(String token,UUID request,Function<Context,T> work){throw unavailable();}
        };
        return new ProductionCourierComposition.Services(admission,()->{throw unavailable();},ProductionCourierGuard.disabled(),null,null);
    }
    @Bean @DependsOnDatabaseInitialization
    ProductionCourierComposition.Services courierServices(DataSource source,Environment environment){
        Duration lifetime = sessionLifetime(environment);
        if(!enabled(environment))return disabled();
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();byte[] limiter=null;
        try{
            CustomerRuntimeRequirements.verify(source);var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            String current=environment.getRequiredProperty("identity.courier-native.environment");
            java.util.function.BooleanSupplier available=()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_staff_environment_matches(?) AND identity.local_admin_environment_matches(?)",Boolean.class,current,current));
            if(!available.getAsBoolean())throw unavailable();
            Clock clock=Clock.systemUTC();var tokens=ProductionCustomerConfiguration.courierTokens(environment,clock);
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));
            encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            limiter=ProductionCustomerConfiguration.secret(environment.getRequiredProperty("customer.security.limiter-hmac"));
            for(byte[] key:verifiers.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            for(byte[] key:encryptors.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            return ProductionCourierComposition.create(source,tokens,protection,new JdbcIdentityRateLimiter(source,limiter),ProductionCustomerConfiguration.customerTransport(environment,clock),clock,available,lifetime,
                    () -> "TEST".equals(current) && current.equals(environment.getProperty("identity.courier-native.environment"))
                            && current.equals(environment.getProperty("shipping.pilot.environment"))
                            && "true".equals(environment.getProperty("shipping.pilot.pickup-team-read-enabled"))
                            && "true".equals(environment.getProperty("shipping.pilot.pickup-enabled"))
                            && enabled(environment) && available.getAsBoolean());
        }catch(Exception invalid){throw new IllegalStateException("COURIER_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));if(limiter!=null)Arrays.fill(limiter,(byte)0);}
    }
    @Bean CourierAdmission courierAdmission(ProductionCourierComposition.Services services){return services.admission();}
    @Bean @org.springframework.beans.factory.annotation.Qualifier("courierRequests") StaffRequestContext courierRequestContext(ProductionCourierComposition.Services services){return services.requests();}
    @Bean CourierDeliverySchedule courierDeliverySchedule(ProductionCourierComposition.Services services){return new CourierDeliverySchedule(services);}
    static final class CourierDeliverySchedule{
        private final ProductionCourierComposition.Services services;
        CourierDeliverySchedule(ProductionCourierComposition.Services services){this.services=services;}
        @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000) public void deliver(){
            if(services.delivery()==null)return;
            try{for(int batch=0;batch<10&&services.delivery().runOne();batch++){}for(int batch=0;batch<10&&services.recoveryDelivery().runOne();batch++){}}
            catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(CourierDeliverySchedule.class).warn("COURIER_DELIVERY_WORKER_UNAVAILABLE");}
        }
    }
}
