package com.elogistic.backend.identity.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class ProductionPricingConfigurationTests {
    @Test void dedicatedPricingDefaultsOffAndCannotEnableInProductionOrCustomerRollout(){
        assertFalse(ProductionPricingConfiguration.enabled(new MockEnvironment()));
        for(String profile:new String[]{"production","prod","demo","migration","PRODUCTION"}){
            var e=valid();e.setActiveProfiles("customer","identity","postgres",profile);
            assertThrows(IllegalStateException.class,()->ProductionPricingConfiguration.enabled(e));
        }
        for(String environment:new String[]{"PRODUCTION","DISABLED","","local"})assertThrows(IllegalStateException.class,()->ProductionPricingConfiguration.enabled(valid().withProperty("identity.pricing-publication.environment",environment)));
        assertThrows(IllegalStateException.class,()->ProductionPricingConfiguration.enabled(valid().withProperty("customer.rollout","PUBLIC")));
        assertThrows(IllegalStateException.class,()->ProductionPricingConfiguration.enabled(valid().withProperty("server.forward-headers-strategy","NATIVE")));
        assertTrue(ProductionPricingConfiguration.enabled(valid()));
    }
    private MockEnvironment valid(){var e=new MockEnvironment().withProperty("identity.pricing-publication.enabled","true").withProperty("identity.pricing-publication.environment","TEST").withProperty("customer.rollout","SANDBOX");e.setActiveProfiles("customer","identity","postgres");return e;}
}
