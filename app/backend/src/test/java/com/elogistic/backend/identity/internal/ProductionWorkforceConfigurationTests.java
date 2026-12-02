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
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("identity.workforce-management.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("server.ssl.enabled","true").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("identity","postgres","customer");for(String purpose:new String[]{"staff","operations","courier-native"}){env.withProperty("identity."+purpose+".enabled","true").withProperty("identity."+purpose+".environment","TEST");}return env;}
}
