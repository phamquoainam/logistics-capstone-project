package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class IamOperationsConfigurationTests {
    private MockEnvironment enabled(){var e=new MockEnvironment().withProperty("identity.iam-operations-read.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("server.ssl.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("identity","postgres");return e;}
    @Test void independentDefaultOffAndIsolatedLocalTestRequirements(){assertFalse(ProductionIamOperationsConfiguration.enabled(new MockEnvironment().withProperty("identity.security-events.enabled","true")));assertTrue(ProductionIamOperationsConfiguration.enabled(enabled()));for(String profile:new String[]{"prod","production","demo","migration"}){var e=enabled();e.setActiveProfiles("identity","postgres",profile);assertThrows(IllegalStateException.class,()->ProductionIamOperationsConfiguration.enabled(e));}for(String key:new String[]{"identity.admin-dashboard.environment","server.ssl.enabled","customer.rollout","server.forward-headers-strategy","identity.iam-operations-read.enabled"})assertThrows(IllegalStateException.class,()->ProductionIamOperationsConfiguration.enabled(enabled().withProperty(key,"unapproved")));}
}
