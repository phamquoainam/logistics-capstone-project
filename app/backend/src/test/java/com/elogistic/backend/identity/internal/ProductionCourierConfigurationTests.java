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
    @Test void shortExpiryRequiresIsolatedCourierHttpsTestHost() {
        assertEquals(java.time.Duration.ofHours(8),ProductionCourierConfiguration.sessionLifetime(valid()));
        assertEquals(java.time.Duration.ofHours(8),ProductionCourierConfiguration.sessionLifetime(
            valid().withProperty("identity.courier-native.environment","LOCAL")));
        assertEquals(java.time.Duration.ofSeconds(120),ProductionCourierConfiguration.sessionLifetime(expiry()));
        for (var entry : java.util.Map.of(
                "identity.courier-native.environment","LOCAL", "identity.courier-native.enabled","false",
                "server.address","0.0.0.0", "server.ssl.enabled","false", "identity.operations.enabled","true",
                "dispatch.network-write.enabled","true", "shipping.pilot.enabled","true", "customer.rollout","PUBLIC").entrySet()) {
            assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.sessionLifetime(
                expiry().withProperty(entry.getKey(),entry.getValue())));
        }
        for (String key : ProductionCourierConfiguration.AUTH_ONLY_DISABLED_FEATURES) {
            assertThrows(IllegalStateException.class, () -> ProductionCourierConfiguration.sessionLifetime(
                expiry().withProperty(key,"true")), key);
        }
        var extra = expiry();
        extra.addActiveProfile("shared");
        assertThrows(IllegalStateException.class,()->ProductionCourierConfiguration.sessionLifetime(extra));
    }
    private MockEnvironment expiry() {
        var env = valid().withProperty("server.address","127.0.0.1").withProperty("server.ssl.enabled","true");
        for (String key : ProductionCourierConfiguration.AUTH_ONLY_DISABLED_FEATURES) env.setProperty(key, "false");
        env.addActiveProfile("courier-auth-only-expiry");
        return env;
    }
    private MockEnvironment valid(){var env=new MockEnvironment().withProperty("identity.courier-native.enabled","true").withProperty("identity.courier-native.environment","TEST").withProperty("customer.rollout","SANDBOX");env.setActiveProfiles("customer","identity","postgres");return env;}
}
