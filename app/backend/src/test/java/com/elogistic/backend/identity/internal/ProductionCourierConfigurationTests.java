package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionCourierConfigurationTests{
    @Test void nativeCourierDefaultsOffAndRequiresEveryLocalTestGate(){
        assertFalse(ProductionCourierConfiguration.enabled(new MockEnvironment()));
        for(String flag:new String[]{"TRUE","1","","yes"})assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(valid().withProperty("identity.courier-native.enabled",flag)));
        for(String profile:new String[]{"production","PRODUCTION","prod","demo","migration"}){var env=valid();env.setActiveProfiles("customer","identity","postgres",profile);assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(env));}
        for(String[] profiles:new String[][]{{"customer","identity"},{"customer","postgres"},{"identity","postgres"}}){var env=valid();env.setActiveProfiles(profiles);assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(env));}
        for(String realm:new String[]{"PRODUCTION","DISABLED","local",""})assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(valid().withProperty("identity.courier-native.environment",realm)));
        assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertTrue(ProductionCourierConfiguration.enabled(valid()));assertTrue(ProductionCourierConfiguration.enabled(valid().withProperty("identity.courier-native.environment","LOCAL")));
    }
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("identity.courier-native.enabled","true").withProperty("identity.courier-native.environment","TEST").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("customer","identity","postgres");return env;}
}
