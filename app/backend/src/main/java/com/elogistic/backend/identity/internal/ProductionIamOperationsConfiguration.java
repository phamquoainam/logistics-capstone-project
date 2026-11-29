package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Reviewed D7 has the same isolated physical/TLS requirements as D5, independently default off. */
@Configuration @Profile("identity")
public class ProductionIamOperationsConfiguration {
    static boolean enabled(Environment environment){
        return ProductionSecurityEventsConfiguration.localTestEnabled(environment,"identity.iam-operations-read.enabled");
    }
    @Bean @DependsOnDatabaseInitialization
    IdentityIamOperationsQueries iamOperationsQueries(DataSource source,Environment e,ProductionAccessAdmission admission,@Qualifier("identityHttpClock")Clock clock){
        JdbcIamOperationsProjection projection=null;
        if(enabled(e)){try{CustomerRuntimeRequirements.verify(source);projection=new JdbcIamOperationsProjection(source,e.getRequiredProperty("identity.admin-dashboard.environment"));projection.requireAvailable();}catch(RuntimeException invalid){throw new IllegalStateException("IAM_OPERATIONS_RUNTIME_CONFIGURATION_INVALID");}}
        return ProductionIdentityAdministrationComposition.iamOperations(source,admission,clock,projection);
    }
    @Bean ProductionIamOperationsHttp iamOperationsHttp(IdentityIamOperationsQueries queries,IdentityAdministrationCommands authority){return new ProductionIamOperationsHttp(queries,authority);}
}
