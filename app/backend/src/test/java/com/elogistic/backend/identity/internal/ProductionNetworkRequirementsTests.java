package com.elogistic.backend.identity.internal;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionNetworkRequirementsTests {
    @Test void networkWritesAreDefaultOffAndRequireTheAcceptedLocalTestBindings(){
        assertFalse(ProductionNetworkRequirements.enabled(new MockEnvironment()));
        assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(new MockEnvironment().withProperty("dispatch.network-write.enabled","TRUE")));
        assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(new MockEnvironment().withProperty("merchant.network-coverage-write.enabled","true")));
        for(String flag:new String[]{"identity.admin-dashboard.enabled","identity.operations.enabled","server.ssl.enabled"})assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(valid().withProperty(flag,"false")));
        assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(valid().withProperty("identity.operations.environment","LOCAL")));
        assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        for(String profile:new String[]{"prod","production","demo","migration"}){var env=valid();env.setActiveProfiles("identity","postgres","customer",profile);assertThrows(IllegalStateException.class,()->ProductionNetworkRequirements.enabled(env));}
        assertTrue(ProductionNetworkRequirements.enabled(valid()));
        assertTrue(ProductionNetworkRequirements.enabled(valid().withProperty("merchant.network-coverage-write.enabled","true")));
    }
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("dispatch.network-write.enabled","true").withProperty("identity.admin-dashboard.enabled","true").withProperty("identity.admin-dashboard.environment","TEST").withProperty("identity.operations.enabled","true").withProperty("identity.operations.environment","TEST").withProperty("server.ssl.enabled","true").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("identity","postgres","customer");return env;}
}
