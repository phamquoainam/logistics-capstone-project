package com.elogistic.backend.identity.internal;

import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class StaffDirectoryConfigurationTests {
    private MockEnvironment enabled(){var e=new MockEnvironment().withProperty("identity.staff-directory.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("server.ssl.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("identity","postgres");return e;}
    @Test void defaultOffAndExactFlagAreRequired(){assertFalse(ProductionStaffDirectoryConfiguration.enabled(new MockEnvironment()));assertThrows(IllegalStateException.class,()->ProductionStaffDirectoryConfiguration.enabled(new MockEnvironment().withProperty("identity.staff-directory.enabled","yes")));}
    @Test void onlyIsolatedLocalTestProfilesAreAdmitted(){assertTrue(ProductionStaffDirectoryConfiguration.enabled(enabled()));for(String profile:new String[]{"prod","production","demo","migration"}){var e=enabled();e.setActiveProfiles("identity","postgres",profile);assertThrows(IllegalStateException.class,()->ProductionStaffDirectoryConfiguration.enabled(e));}}
    @Test void missingEnvironmentSandboxOrForwardedTrustFailsClosed(){for(String key:new String[]{"identity.admin-dashboard.environment","customer.rollout","server.forward-headers-strategy","server.ssl.enabled"}){var e=enabled().withProperty(key,"unapproved");assertThrows(IllegalStateException.class,()->ProductionStaffDirectoryConfiguration.enabled(e));}assertThrows(IllegalStateException.class,()->ProductionStaffDirectoryConfiguration.enabled(enabled().withProperty("server.ssl.enabled","false")));}
}
