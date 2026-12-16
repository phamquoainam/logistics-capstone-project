package com.elogistic.backend.dispatch.internal;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class LinehaulRerouteNetworkConfigurationTests {
    private MockEnvironment environment(){
        var env=new MockEnvironment();env.setActiveProfiles("customer","identity","postgres");
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("identity.admin-dashboard.environment","TEST");
        env.setProperty("customer.rollout","SANDBOX");env.setProperty("identity.operations.enabled","true");return env;
    }
    @Test void rerouteGateIsExplicitAndIndependentFromInventoryWrites(){
        var env=environment();assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        env.setProperty("shipping.pilot.linehaul-reroute-enabled","true");assertTrue(StationSortingConfiguration.rerouteEnabled(env));
        assertFalse(StationSortingConfiguration.enabled(env));
        for(String property:new String[]{"shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","merchant.network-coverage-write.enabled"}){
            env.setProperty(property,"false");assertTrue(StationSortingConfiguration.rerouteEnabled(env));
        }
        env.setProperty("identity.operations.enabled","false");assertFalse(StationSortingConfiguration.rerouteEnabled(env));
    }
    @Test void rerouteGateRejectsMismatchedSandboxEnvironmentAndMissingPostgres(){
        var env=environment();env.setProperty("shipping.pilot.linehaul-reroute-enabled","true");
        for(String mode:new String[]{"STAGING","PRODUCTION","DISABLED"}){
            env.setProperty("shipping.pilot.environment",mode);env.setProperty("identity.admin-dashboard.environment",mode);
            assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        }
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("identity.admin-dashboard.environment","LOCAL");assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        env.setProperty("identity.admin-dashboard.environment","TEST");env.setProperty("customer.rollout","LIVE");assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        env.setProperty("customer.rollout","SANDBOX");env.setActiveProfiles("customer","identity");assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        for(String profile:new String[]{"prod","production"}){
            env.setActiveProfiles("customer","identity","postgres",profile);assertFalse(StationSortingConfiguration.rerouteEnabled(env));
        }
    }
}
