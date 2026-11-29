package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** Owner-approved ADR-0019 only: default-off ordinary IAM onboarding, never an operator bootstrap. */
@Configuration @Profile("identity")
public class ProductionIamOnboardingConfiguration {
    public record Services(ProductionIamInvitationHttp http,IamInvitationJobs jobs)implements AutoCloseable{public void close(){if(jobs!=null)jobs.close();}}
    static boolean enabled(Environment environment){
        boolean enabled=ProductionAdminOnboardingConfiguration.flag(environment,"identity.iam-onboarding.enabled");
        boolean delivery=ProductionAdminOnboardingConfiguration.flag(environment,"identity.iam-onboarding.delivery-enabled");
        if(!enabled){if(delivery)throw new IllegalStateException("IAM_ONBOARDING_REQUIRED");return false;}
        var profiles=new HashSet<String>();for(String p:environment.getActiveProfiles())profiles.add(p.toLowerCase(Locale.ROOT));
        if(!profiles.containsAll(Set.of("identity","postgres"))||profiles.stream().anyMatch(Set.of("production","prod","demo","migration")::contains)
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.admin-dashboard.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("IAM_LOCAL_TEST_ISOLATION_REQUIRED");
        return true;
    }
    @Bean(destroyMethod="close") @DependsOnDatabaseInitialization
    Services iamOnboardingServices(DataSource source,Environment environment,IdentityBrowserState browser,IdentityRateLimiter limiter,ProductionAccessAdmission admission,@Qualifier("identityHttpClock")Clock clock){
        if(!enabled(environment))return new Services(ProductionIamInvitationHttp.disabled(),null);
        Map<String,byte[]> verifiers=Map.of(),encryptors=Map.of();IamInvitationJobs jobs=null;
        try{
            CustomerRuntimeRequirements.verify(source);var jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(3);
            String current=environment.getRequiredProperty("identity.admin-dashboard.environment");
            java.util.function.BooleanSupplier bound=()->Boolean.TRUE.equals(jdbc.queryForObject("SELECT identity.local_admin_environment_matches(?)",Boolean.class,current));
            if(!bound.getAsBoolean())throw new IllegalStateException();
            if(source instanceof com.zaxxer.hikari.HikariDataSource pool&&(pool.getMaximumPoolSize()<2||pool.getConnectionTimeout()>10000))throw new IllegalStateException();
            verifiers=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.proof-verifier-keys"));encryptors=ProductionCustomerConfiguration.ring(environment.getRequiredProperty("customer.security.delivery-encryption-keys"));
            byte[] limiterKey=ProductionCustomerConfiguration.secret(environment.getRequiredProperty("identity.security.limiter-hmac"));
            try{for(byte[] k:verifiers.values())if(Arrays.equals(k,limiterKey))throw new IllegalStateException();for(byte[] k:encryptors.values())if(Arrays.equals(k,limiterKey))throw new IllegalStateException();}finally{Arrays.fill(limiterKey,(byte)0);}
            var protection=new InvitationProtection(verifiers,environment.getRequiredProperty("customer.security.current-proof-key"),encryptors,environment.getRequiredProperty("customer.security.current-encryption-key"));
            var policy=new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(30));
            String origin=environment.getRequiredProperty("identity.security.origin");SmtpCustomerDelivery transport=null;
            if(ProductionAdminOnboardingConfiguration.flag(environment,"identity.iam-onboarding.delivery-enabled")){
                if(!origin.equals(environment.getRequiredProperty("customer.security.origin")))throw new IllegalStateException();
                transport=ProductionCustomerConfiguration.customerTransport(environment,clock);
            }
            var outbox=new JdbcInvitationOutbox(source,protection,policy,clock);
            jobs=new IamInvitationJobs(outbox,transport,bound,clock);jobs.start();
            var issuer=jobs.guard(new SecureInvitationIssuer(protection,outbox));
            var http=new ProductionIamInvitationHttp(ProductionIdentityProvisionComposition.create(source,issuer,clock,Duration.ofHours(24)),
                ProductionIdentityAdministrationComposition.create(source,admission,issuer,clock,Duration.ofHours(24)),
                ProductionIdentityActivationComposition.create(source,protection,clock,Duration.ofHours(24)),admission,browser,limiter,origin,jobs::ready);
            return new Services(http,jobs);
        }catch(Exception failure){if(jobs!=null)jobs.close();throw new IllegalStateException("IAM_ONBOARDING_RUNTIME_CONFIGURATION_INVALID");}
        finally{verifiers.values().forEach(k->Arrays.fill(k,(byte)0));encryptors.values().forEach(k->Arrays.fill(k,(byte)0));}
    }
    @Bean ProductionIamInvitationHttp iamInvitationHttp(Services services){return services.http();}
}
