package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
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
@Configuration @Profile("customer") @Import(ProductionPricingWebConfiguration.class)
public class ProductionPricingConfiguration {
    static boolean enabled(Environment environment){
        String raw=environment.getProperty("identity.pricing-publication.enabled","false");
        if(!Set.of("true","false").contains(raw))throw new IllegalStateException("PRICING_CONFIGURATION_INVALID");
        if(raw.equals("false"))return false;
        var profiles=Set.of(environment.getActiveProfiles());
        if(!profiles.containsAll(Set.of("customer","identity","postgres"))
            ||profiles.stream().anyMatch(p->Set.of("production","prod","demo","migration").contains(p.toLowerCase(Locale.ROOT)))
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
            ||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.pricing-publication.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("PRICING_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    private static PricingPublicationAdmission.Failure invalid(){return new PricingPublicationAdmission.Failure(PricingPublicationAdmission.Code.SERVICE_UNAVAILABLE);}
    private static ProductionPricingComposition.Services disabled(){
        var admission=new PricingPublicationAdmission(){
            public <T>T execute(String token,UUID request,Function<Context,T> work){throw invalid();}
            public void requireCurrent(Context c){throw invalid();}
        };
        return new ProductionPricingComposition.Services(admission,()->{throw invalid();},ProductionPricingGuard.disabled(),null);
    }
    @Bean @DependsOnDatabaseInitialization
    ProductionPricingComposition.Services pricingServices(DataSource source,Environment environment){
        if(!enabled(environment))return disabled();
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();byte[] limiter=null;
        try {
            CustomerRuntimeRequirements.verify(source);var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            String current=environment.getRequiredProperty("identity.pricing-publication.environment");
            java.util.function.BooleanSupplier available=()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_staff_environment_matches(?) AND identity.local_admin_environment_matches(?)",Boolean.class,current,current));
            if(!available.getAsBoolean())throw new IllegalStateException();
            Clock clock=Clock.systemUTC();var tokens=ProductionCustomerConfiguration.pricingTokens(environment,clock);
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));
            encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            limiter=ProductionCustomerConfiguration.secret(environment.getRequiredProperty("customer.security.limiter-hmac"));
            for(byte[] key:verifiers.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            for(byte[] key:encryptors.values())if(Arrays.equals(limiter,key))throw new IllegalArgumentException();
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            return ProductionPricingComposition.create(source,tokens,protection,new JdbcIdentityRateLimiter(source,limiter),ProductionCustomerConfiguration.customerTransport(environment,clock),environment.getRequiredProperty("customer.security.origin"),current,clock,available);
        }catch(Exception unavailable){throw new IllegalStateException("PRICING_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));if(limiter!=null)Arrays.fill(limiter,(byte)0);}
    }
    @Bean PricingPublicationAdmission pricingPublicationAdmission(ProductionPricingComposition.Services services){return services.admission();}
    @Bean @org.springframework.beans.factory.annotation.Qualifier("pricingRequests") StaffRequestContext pricingRequestContext(ProductionPricingComposition.Services services){return services.requests();}
    @Bean StaffDeliverySchedule pricingDeliverySchedule(ProductionPricingComposition.Services services){return new StaffDeliverySchedule(services);}
    static final class StaffDeliverySchedule {
        private final ProductionPricingComposition.Services services;
        StaffDeliverySchedule(ProductionPricingComposition.Services services){this.services=services;}
        @org.springframework.scheduling.annotation.Scheduled(fixedDelay=1000) public void deliver(){
            if(services.delivery()==null)return;
            try{for(int batch=0;batch<10&&services.delivery().runOne();batch++){/* bounded transactions */}}
            catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(StaffDeliverySchedule.class).warn("PRICING_DELIVERY_WORKER_UNAVAILABLE");}
        }
    }

}
