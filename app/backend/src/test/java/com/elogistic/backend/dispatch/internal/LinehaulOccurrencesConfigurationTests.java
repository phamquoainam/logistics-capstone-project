package com.elogistic.backend.dispatch.internal;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class LinehaulOccurrencesConfigurationTests {
    private static Map<String,Object> settings(){
        var properties=new HashMap<String,Object>();
        for(String key:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled",
            "merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled",
            "shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled",
            "identity.courier-native.enabled","shipping.pilot.linehaul-handover-enabled",
            "shipping.pilot.linehaul-source-enabled"))properties.put(key,true);
        properties.put("shipping.pilot.environment","TEST");
        properties.put("identity.admin-dashboard.environment","TEST");
        properties.put("identity.courier-native.environment","TEST");
        properties.put("customer.rollout","SANDBOX");return properties;
    }
    private static boolean enabled(Map<String,Object> properties,String...profiles){
        var environment=new MockEnvironment();environment.setActiveProfiles(profiles);
        environment.getPropertySources().addFirst(new MapPropertySource("isolated-fixture",properties));
        return LinehaulOccurrencesConfiguration.enabled(environment);
    }
    @Test void sourceAndPhysicalFlagsCannotBypassAnyExistingNativePlanningGate(){
        assertFalse(enabled(Map.of(),"customer","identity","postgres"));
        assertTrue(enabled(settings(),"customer","identity","postgres"));
        for(String key:settings().keySet())if(key.endsWith("enabled")){
            var properties=settings();properties.remove(key);assertFalse(enabled(properties,"customer","identity","postgres"),key);
            properties.put(key,false);assertFalse(enabled(properties,"customer","identity","postgres"),key);
        }
    }
    @Test void sourceIsUnavailableOutsideTheAcceptedInstallationAndSandbox(){
        assertFalse(enabled(settings(),"customer","identity"));
        for(String profile:List.of("prod","production"))assertFalse(enabled(settings(),"customer","identity","postgres",profile));
        for(String mode:List.of("PRODUCTION","STAGING","DISABLED")){
            var properties=settings();properties.put("shipping.pilot.environment",mode);
            properties.put("identity.courier-native.environment",mode);properties.put("identity.admin-dashboard.environment",mode);
            assertFalse(enabled(properties,"customer","identity","postgres"));
        }
        for(String key:List.of("identity.courier-native.environment","identity.admin-dashboard.environment","customer.rollout")){
            var properties=settings();properties.put(key,"LOCAL");assertFalse(enabled(properties,"customer","identity","postgres"));
        }
    }
    @Test void lifecycleRequiresItsOwnFlagAndAllReceivingAndNativeSourceGates(){
        var properties=settings();properties.put("shipping.pilot.linehaul-transport-enabled",true);properties.put("shipping.pilot.linehaul-receiving-enabled",true);
        var environment=new MockEnvironment();environment.setActiveProfiles("customer","identity","postgres");
        environment.getPropertySources().addFirst(new MapPropertySource("lifecycle",properties));
        assertFalse(LinehaulOccurrencesConfiguration.lifecycleEnabled(environment));
        properties.put("shipping.pilot.linehaul-lifecycle-source-enabled",true);assertTrue(LinehaulOccurrencesConfiguration.lifecycleEnabled(environment));
        for(String key:new ArrayList<>(properties.keySet()))if(key.endsWith("enabled")){
            properties.put(key,false);assertFalse(LinehaulOccurrencesConfiguration.lifecycleEnabled(environment),key);properties.put(key,true);
        }
        environment.setActiveProfiles("customer","identity","postgres","production");assertFalse(LinehaulOccurrencesConfiguration.lifecycleEnabled(environment));
    }


    private static MockEnvironment routingEnvironment(){
        var environment=new MockEnvironment();environment.setActiveProfiles("customer","identity","postgres");
        environment.setProperty("shipping.pilot.environment","TEST");environment.setProperty("identity.admin-dashboard.environment","TEST");
        environment.setProperty("customer.rollout","SANDBOX");return environment;
    }
    @Test void routingRetentionNeedsItsOwnFlagWithoutReenablingPhysicalWriters(){
        var env=routingEnvironment();assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
        env.setProperty("shipping.pilot.linehaul-routing-source-enabled","true");assertTrue(LinehaulOccurrencesConfiguration.routingEnabled(env));
        assertFalse(LinehaulOccurrencesConfiguration.enabled(env));assertFalse(LinehaulOccurrencesConfiguration.lifecycleEnabled(env));
        for(String key:List.of("shipping.pilot.linehaul-reroute-enabled","shipping.pilot.linehaul-handover-enabled",
            "shipping.pilot.linehaul-transport-enabled","shipping.pilot.linehaul-receiving-enabled","identity.courier-native.enabled")){
            env.setProperty(key,"false");assertTrue(LinehaulOccurrencesConfiguration.routingEnabled(env),key);
        }
        env.setProperty("shipping.pilot.linehaul-routing-source-enabled","false");assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
    }
    @Test void routingRetentionRejectsProductionMismatchedBindingAndMissingPostgres(){
        var env=routingEnvironment();env.setProperty("shipping.pilot.linehaul-routing-source-enabled","true");
        for(String mode:List.of("PRODUCTION","STAGING","DISABLED")){
            env.setProperty("shipping.pilot.environment",mode);env.setProperty("identity.admin-dashboard.environment",mode);
            assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
        }
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("identity.admin-dashboard.environment","LOCAL");assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
        env.setProperty("identity.admin-dashboard.environment","TEST");env.setProperty("customer.rollout","LIVE");assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
        env.setProperty("customer.rollout","SANDBOX");
        for(String[] profiles:List.of(new String[]{"customer","identity"},new String[]{"customer","identity","postgres","production"},new String[]{"customer","identity","postgres","prod"})){
            env.setActiveProfiles(profiles);assertFalse(LinehaulOccurrencesConfiguration.routingEnabled(env));
        }
    }

}
