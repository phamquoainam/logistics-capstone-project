package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class SecurityEventsConfigurationTests {
    private MockEnvironment enabled(){var e=new MockEnvironment().withProperty("identity.security-events.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("server.ssl.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("identity","postgres");return e;}
    @Test void defaultOffExactFlagAndIsolatedProfilesAreRequired(){assertFalse(ProductionSecurityEventsConfiguration.enabled(new MockEnvironment()));assertTrue(ProductionSecurityEventsConfiguration.enabled(enabled()));assertThrows(IllegalStateException.class,()->ProductionSecurityEventsConfiguration.enabled(new MockEnvironment().withProperty("identity.security-events.enabled","yes")));for(String profile:new String[]{"prod","production","demo","migration"}){var e=enabled();e.setActiveProfiles("identity","postgres",profile);assertThrows(IllegalStateException.class,()->ProductionSecurityEventsConfiguration.enabled(e));}}
    @Test void missingPhysicalEnvironmentTlsOrSandboxConfigurationFailsClosed(){for(String key:new String[]{"identity.admin-dashboard.environment","server.ssl.enabled","customer.rollout","server.forward-headers-strategy"})assertThrows(IllegalStateException.class,()->ProductionSecurityEventsConfiguration.enabled(enabled().withProperty(key,"unapproved")));}
}
