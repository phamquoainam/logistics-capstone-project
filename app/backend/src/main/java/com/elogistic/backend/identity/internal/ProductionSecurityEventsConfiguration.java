package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** D5 source/test only, default off and no binding/provisioning side effects. */
@Configuration @Profile("identity")
public class ProductionSecurityEventsConfiguration {
    static boolean enabled(Environment e){
        return localTestEnabled(e,"identity.security-events.enabled");
    }
    static boolean localTestEnabled(Environment e,String flag){
        if(!ProductionAdminOnboardingConfiguration.flag(e,flag))return false;
        var profiles=new HashSet<String>();for(String p:e.getActiveProfiles())profiles.add(p.toLowerCase(Locale.ROOT));
        if(!profiles.containsAll(Set.of("identity","postgres"))||profiles.stream().anyMatch(Set.of("production","prod","demo","migration")::contains)||!"SANDBOX".equals(e.getProperty("customer.rollout"))||!ProductionAdminOnboardingConfiguration.flag(e,"identity.admin-dashboard.enabled")||!ProductionAdminOnboardingConfiguration.flag(e,"server.ssl.enabled")||!Set.of("LOCAL","TEST").contains(e.getProperty("identity.admin-dashboard.environment","DISABLED"))||!"NONE".equalsIgnoreCase(e.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("SECURITY_EVENTS_LOCAL_TEST_REQUIRED");
        return true;
    }
    @Bean @DependsOnDatabaseInitialization
    IdentitySecurityEventQueries securityEventQueries(DataSource source,Environment e,ProductionAccessAdmission admission,@Qualifier("identityHttpClock")Clock clock){
        JdbcSecurityEventProjection projection=null;
        if(enabled(e)){try{CustomerRuntimeRequirements.verify(source);projection=new JdbcSecurityEventProjection(source,e.getRequiredProperty("identity.admin-dashboard.environment"));projection.requireAvailable();}catch(RuntimeException invalid){throw new IllegalStateException("SECURITY_EVENTS_RUNTIME_CONFIGURATION_INVALID");}}
        return ProductionIdentityAdministrationComposition.securityEvents(source,admission,clock,projection);
    }
    @Bean ProductionSecurityEventsHttp securityEventsHttp(IdentitySecurityEventQueries queries,IdentityAdministrationCommands authority){return new ProductionSecurityEventsHttp(queries,authority);}
}
