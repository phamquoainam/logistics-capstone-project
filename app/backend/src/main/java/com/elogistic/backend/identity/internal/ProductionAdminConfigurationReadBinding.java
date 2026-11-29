package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.internal.infrastructure.CustomerRuntimeRequirements;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** Owner-local startup check only. No binding, provisioning, grants or migration side effects. */
@Configuration(proxyBeanMethods=false) @Profile("identity")
public class ProductionAdminConfigurationReadBinding {
    @Bean @DependsOnDatabaseInitialization
    @ConditionalOnProperty(name="platform.admin-configuration-read.enabled",havingValue="true")
    Object adminConfigurationPhysicalBinding(DataSource source,Environment environment){
        try{
            CustomerRuntimeRequirements.verify(source);
            String expected=environment.getRequiredProperty("identity.admin-dashboard.environment");
            try(var connection=source.getConnection();var query=connection.prepareStatement("SELECT identity.local_admin_environment_matches(?)")){
                query.setQueryTimeout(3);query.setString(1,expected);
                try(var rows=query.executeQuery()){if(!rows.next()||!rows.getBoolean(1))throw new IllegalStateException();}
            }
            return new Object();
        }catch(Exception unavailable){throw new IllegalStateException("CONFIGURATION_READ_BINDING_INVALID");}
    }
}
