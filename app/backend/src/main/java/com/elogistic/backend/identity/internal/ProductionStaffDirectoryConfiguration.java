package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentityAdministration;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Owner-approved D4, default off. Never binds an environment or provisions a principal. */
@Configuration @Profile("identity")
public class ProductionStaffDirectoryConfiguration {
    static boolean enabled(Environment environment){
        if(!ProductionAdminOnboardingConfiguration.flag(environment,"identity.staff-directory.enabled"))return false;
        var profiles=new HashSet<String>();for(String value:environment.getActiveProfiles())profiles.add(value.toLowerCase(Locale.ROOT));
        if(!profiles.containsAll(Set.of("identity","postgres"))||profiles.stream().anyMatch(Set.of("production","prod","demo","migration")::contains)
            ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
            ||!ProductionAdminOnboardingConfiguration.flag(environment,"identity.admin-dashboard.enabled")
            ||!ProductionAdminOnboardingConfiguration.flag(environment,"server.ssl.enabled")
            ||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.admin-dashboard.environment","DISABLED"))
            ||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE")))throw new IllegalStateException("STAFF_DIRECTORY_LOCAL_TEST_REQUIRED");
        return true;
    }
    @Bean @DependsOnDatabaseInitialization
    IdentityStaffDirectoryQueries staffDirectoryQueries(DataSource source,Environment environment,ProductionAccessAdmission admission,@Qualifier("identityHttpClock")Clock clock){
        JdbcStaffDirectoryProjection projection=null;
        if(enabled(environment)){
            try{CustomerRuntimeRequirements.verify(source);projection=new JdbcStaffDirectoryProjection(source,environment.getRequiredProperty("identity.admin-dashboard.environment"));projection.requireAvailable();}
            catch(RuntimeException invalid){throw new IllegalStateException("STAFF_DIRECTORY_RUNTIME_CONFIGURATION_INVALID");}
        }
        return ProductionIdentityAdministrationComposition.staffDirectory(source,admission,clock,projection);
    }
    @Bean ProductionStaffDirectoryHttp staffDirectoryHttp(IdentityStaffDirectoryQueries queries,IdentityAdministrationCommands authority){return new ProductionStaffDirectoryHttp(queries,authority);}
}
