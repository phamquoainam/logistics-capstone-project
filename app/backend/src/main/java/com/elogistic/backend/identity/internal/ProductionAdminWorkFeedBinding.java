package com.elogistic.backend.identity.internal;

import com.elogistic.backend.identity.internal.infrastructure.CustomerRuntimeRequirements;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(name="notifications.admin-work-feed.enabled",havingValue="true")
public class ProductionAdminWorkFeedBinding {
    public ProductionAdminWorkFeedBinding(Environment environment){
        var profiles=new HashSet<String>();for(String profile:environment.getActiveProfiles())profiles.add(profile.toLowerCase(Locale.ROOT));
        if(!profiles.containsAll(Set.of("identity","postgres","customer"))||profiles.stream().anyMatch(Set.of("prod","production","demo","migration")::contains)||!"SANDBOX".equals(environment.getProperty("customer.rollout"))||!Set.of("LOCAL","TEST").contains(environment.getProperty("identity.admin-dashboard.environment","DISABLED"))||!environment.getProperty("server.ssl.enabled",Boolean.class,false)||!"NONE".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy","NONE"))||!environment.getProperty("merchant.admin-governance.enabled",Boolean.class,false)||!environment.getProperty("identity.admin-dashboard.enabled",Boolean.class,false)||!environment.getProperty("identity.admin-governance-step-up.enabled",Boolean.class,false)||!environment.getProperty("identity.business-contact.enabled",Boolean.class,false))throw new IllegalStateException("ADMIN_WORK_FEED_LOCAL_TEST_REQUIRED");
    }
    @Bean @DependsOnDatabaseInitialization Object adminWorkFeedPhysicalBinding(DataSource source,Environment environment){
        try{CustomerRuntimeRequirements.verify(source);try(var connection=source.getConnection();var query=connection.prepareStatement("SELECT identity.local_admin_environment_matches(?)")){query.setQueryTimeout(3);query.setString(1,environment.getRequiredProperty("identity.admin-dashboard.environment"));try(var rows=query.executeQuery()){if(!rows.next()||!rows.getBoolean(1))throw new IllegalStateException();}}return new Object();}
        catch(Exception unavailable){throw new IllegalStateException("ADMIN_WORK_FEED_BINDING_INVALID");}
    }
}
