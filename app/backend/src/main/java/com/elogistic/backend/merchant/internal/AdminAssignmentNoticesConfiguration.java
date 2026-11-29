package com.elogistic.backend.merchant.internal;

import com.elogistic.backend.identity.api.admin.*;
import com.elogistic.backend.merchant.api.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcMerchantAdminAssignmentNotices;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods=false) @Profile("identity")
@ConditionalOnProperty(name="merchant.admin-governance.enabled",havingValue="true")
public class AdminAssignmentNoticesConfiguration {
    @Bean MerchantAdminAssignmentNotices merchantAdminAssignmentNotices(DataSource source,AdminAdmission reads,AdminCommandAdmission commands,MerchantGovernance governance,@Qualifier("identityHttpClock")Clock clock,Environment environment){return new JdbcMerchantAdminAssignmentNotices(source,reads,commands,governance,clock,environment.getProperty("notifications.admin-work-feed.enabled",Boolean.class,false));}
}
