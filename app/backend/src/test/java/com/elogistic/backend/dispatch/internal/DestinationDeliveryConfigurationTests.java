package com.elogistic.backend.dispatch.internal;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class DestinationDeliveryConfigurationTests {
    private static MockEnvironment env(){
        var e=new MockEnvironment();e.setActiveProfiles("identity","customer","postgres");var p=new HashMap<String,Object>();
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled",
            "shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled",
            "shipping.pilot.linehaul-handover-enabled","shipping.pilot.linehaul-transport-enabled","shipping.pilot.linehaul-receiving-enabled",
            "shipping.pilot.destination-delivery-read-enabled","identity.courier-native.enabled"))p.put(flag,true);
        p.put("shipping.pilot.environment","TEST");p.put("identity.admin-dashboard.environment","TEST");p.put("identity.courier-native.environment","TEST");
        p.put("customer.rollout","SANDBOX");e.getPropertySources().addFirst(new MapPropertySource("owned",p));return e;
    }
    @Test void physicalReadIsDefaultOffAndCannotBypassAnyOwningUpstreamGate(){
        var complete=env();assertTrue(DestinationDeliveryConfiguration.enabled(complete));
        for(String flag:((MapPropertySource)complete.getPropertySources().get("owned")).getSource().keySet()){
            if(!flag.endsWith("enabled"))continue;var e=env();((MapPropertySource)e.getPropertySources().get("owned")).getSource().remove(flag);
            assertFalse(DestinationDeliveryConfiguration.enabled(e),flag);
        }
    }
    @Test void physicalReadCannotActivateOnWrongEnvironmentOrProductionProfiles(){
        var e=env();((MapPropertySource)e.getPropertySources().get("owned")).getSource().put("identity.courier-native.environment","LOCAL");assertFalse(DestinationDeliveryConfiguration.enabled(e));
        for(String profile:List.of("prod","production")){e=env();e.setActiveProfiles("identity","customer","postgres",profile);assertFalse(DestinationDeliveryConfiguration.enabled(e));}
        e=env();e.setActiveProfiles("identity","customer");assertFalse(DestinationDeliveryConfiguration.enabled(e));
    }
}
