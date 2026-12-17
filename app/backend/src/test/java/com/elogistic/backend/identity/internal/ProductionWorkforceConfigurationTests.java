package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class ProductionWorkforceConfigurationTests {
    @Test void workforceIsDefaultOffAndRequiresEveryExistingPurposeInSameLocalTestBinding(){
        assertFalse(ProductionWorkforceConfiguration.enabled(new MockEnvironment()));
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(new MockEnvironment().withProperty("identity.workforce-management.enabled","TRUE")));
        for(String flag:new String[]{"identity.staff.enabled","identity.operations.enabled","identity.courier-native.enabled","identity.admin-dashboard.enabled","server.ssl.enabled"})assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty(flag,"false")));
        for(String key:new String[]{"identity.staff.environment","identity.operations.environment","identity.courier-native.environment"})assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty(key,"LOCAL")));
        for(String profile:new String[]{"prod","production","demo","migration"}){var env=valid();env.setActiveProfiles("identity","postgres","customer",profile);assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(env));}
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertThrows(IllegalStateException.class,()->ProductionWorkforceConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertTrue(ProductionWorkforceConfiguration.enabled(valid()));
    }
    @Test void stationGrantManagementRequiresSeparateOptInAndValidReceiving() {
        var env = valid().withProperty("shipping.pilot.environment", "TEST")
                .withProperty("shipping.pilot.pickup-enabled", "true")
                .withProperty("shipping.pilot.pickup-policy-version", "test-version")
                .withProperty("shipping.pilot.pickup-receiving-enabled", "true");
        assertFalse(ProductionWorkforceConfiguration.receivingGrants(env));
        String switchName = "identity.workforce-management.pickup-receiving-enabled";
        env.setProperty(switchName, "TRUE");
        assertThrows(IllegalStateException.class, () -> ProductionWorkforceConfiguration.receivingGrants(env));
        env.setProperty(switchName, "true");
        assertTrue(ProductionWorkforceConfiguration.receivingGrants(env));
        for (String flag : new String[]{"identity.workforce-management.enabled", "identity.admin-dashboard.enabled",
                "shipping.pilot.pickup-enabled", "shipping.pilot.pickup-receiving-enabled", "server.ssl.enabled"}) {
            env.setProperty(flag, "false");
            assertThrows(IllegalStateException.class, () -> ProductionWorkforceConfiguration.receivingGrants(env));
            env.setProperty(flag, "true");
        }
        env.setProperty("shipping.pilot.environment", "LOCAL");
        assertThrows(IllegalStateException.class, () -> ProductionWorkforceConfiguration.receivingGrants(env));
    }
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("identity.workforce-management.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("server.ssl.enabled","true").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("identity","postgres","customer");for(String purpose:new String[]{"staff","operations","courier-native"}){env.withProperty("identity."+purpose+".enabled","true").withProperty("identity."+purpose+".environment","TEST");}return env;}
}
