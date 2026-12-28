package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionOperationsConfigurationTests {
    @Test void dedicatedOpsDefaultsOffAndCannotEnableInProductionOrCustomerRollout(){
        assertFalse(ProductionOperationsConfiguration.enabled(new MockEnvironment()));
        for(String profile:new String[]{"production","prod","demo","migration","PRODUCTION"}){
            var e=valid();e.setActiveProfiles("customer","identity","postgres",profile);
            assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(e));
        }
        for(String environment:new String[]{"PRODUCTION","DISABLED","","local"})assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("identity.operations.environment",environment)));
        assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertTrue(ProductionOperationsConfiguration.enabled(valid()));
        for(var flag:new String[]{"shipping.pilot.dispatcher-reattempt-enabled","shipping.pilot.station-handback-enabled","shipping.pilot.return-handover-enabled"}){
            assertFalse(ProductionOperationsConfiguration.deliveryException(valid(),flag).getAsBoolean());
            assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.deliveryException(valid().withProperty(flag,"TRUE"),flag));
            var e=valid().withProperty(flag,"true").withProperty("shipping.pilot.environment","TEST")
                    .withProperty("shipping.pilot.courier-failure-enabled","true");
            assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.deliveryException(e,flag));
            e.setActiveProfiles("customer","identity","postgres","test");
            var current=ProductionOperationsConfiguration.deliveryException(e,flag);assertTrue(current.getAsBoolean());
            e.setProperty(flag,"false");assertFalse(current.getAsBoolean());
            e.setProperty(flag,"true");e.setProperty("shipping.pilot.courier-failure-enabled","false");assertFalse(current.getAsBoolean());
        }
    }
    @Test void stationCounterRequiresBothTestBindingsAndOptIn(){
        var e=valid().withProperty("shipping.pilot.environment","TEST");
        String flag="shipping.pilot.station-counter-enabled";
        e.setProperty(flag,"true");
        assertFalse(ProductionOperationsConfiguration.stationCounterEnabled(e));
        e.setActiveProfiles("customer","identity","postgres","test");
        assertTrue(ProductionOperationsConfiguration.stationCounterEnabled(e));
        for (String key:new String[]{"identity.operations.environment","shipping.pilot.environment"}) {
            e.setProperty(key,"LOCAL");
            assertFalse(ProductionOperationsConfiguration.stationCounterEnabled(e));
            e.setProperty(key,"TEST");
        }
        for(String state:new String[]{"false","TRUE",""}) {
            e.setProperty(flag,state);
            assertFalse(ProductionOperationsConfiguration.stationCounterEnabled(e));
        }
        e.setProperty(flag,"true");
        e.setActiveProfiles("customer","identity","postgres","test","demo");
        assertThrows(IllegalStateException.class,()->ProductionOperationsConfiguration.stationCounterEnabled(e));
    }
    private MockEnvironment valid(){var e=new MockEnvironment().withProperty("identity.operations.enabled","true").withProperty("identity.operations.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("customer","identity","postgres");return e;}
}
