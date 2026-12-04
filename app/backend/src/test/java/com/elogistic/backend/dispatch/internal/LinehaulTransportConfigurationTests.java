package com.elogistic.backend.dispatch.internal;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class LinehaulTransportConfigurationTests {
    private static MockEnvironment env(){var e=new MockEnvironment();e.setActiveProfiles("identity","customer","postgres");var p=new HashMap<String,Object>();
        for(String flag:List.of("identity.operations.enabled","shipping.pilot.station-inventory-enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-handover-enabled","shipping.pilot.linehaul-transport-enabled","identity.courier-native.enabled"))p.put(flag,true);
        p.put("shipping.pilot.environment","TEST");p.put("identity.admin-dashboard.environment","TEST");p.put("identity.courier-native.environment","TEST");p.put("customer.rollout","SANDBOX");e.getPropertySources().addFirst(new MapPropertySource("owned",p));return e;
    }
    @Test void transportIsDefaultOffAndCannotBypassAnyHandoverOrM2Gate(){
        var complete=env();assertTrue(LinehaulTransportConfiguration.enabled(complete));
        var keys=((MapPropertySource)complete.getPropertySources().get("owned")).getSource().keySet();
        for(String flag:keys)if(flag.endsWith("enabled")){var e=env();((MapPropertySource)e.getPropertySources().get("owned")).getSource().remove(flag);assertFalse(LinehaulTransportConfiguration.enabled(e));}
    }
    @Test void mismatchedNativePurposeEnvironmentOrProductionProfileStayDisabled(){
        var e=env();((MapPropertySource)e.getPropertySources().get("owned")).getSource().put("identity.courier-native.environment","LOCAL");assertFalse(LinehaulTransportConfiguration.enabled(e));
        for(String profile:List.of("prod","production")){e=env();e.setActiveProfiles("identity","customer","postgres",profile);assertFalse(LinehaulTransportConfiguration.enabled(e));}
        e=env();e.setActiveProfiles("identity","customer");assertFalse(LinehaulTransportConfiguration.enabled(e));
    }
}
