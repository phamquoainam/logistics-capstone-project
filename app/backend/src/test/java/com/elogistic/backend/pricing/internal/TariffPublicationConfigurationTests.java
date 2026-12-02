package com.elogistic.backend.pricing.internal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
class TariffPublicationConfigurationTests {
    @Test void publicationDefaultsOffAndRequiresMatchingGenuineLocalTestProducer(){
        assertFalse(TariffPublicationConfiguration.enabled(new MockEnvironment()));
        var env=new MockEnvironment().withProperty("pricing.publication.enabled","true").withProperty("identity.pricing-publication.enabled","true")
            .withProperty("shipping.pilot.environment","TEST").withProperty("identity.pricing-publication.environment","TEST").withProperty("customer.rollout","SANDBOX");
        env.setActiveProfiles("identity","customer","postgres");assertTrue(TariffPublicationConfiguration.enabled(env));
        for(String profile:new String[]{"prod","production","demo","migration"}){
            env.setActiveProfiles("identity","customer","postgres",profile);assertThrows(IllegalStateException.class,()->TariffPublicationConfiguration.enabled(env));
        }
        env.setActiveProfiles("identity","customer","postgres");
        for(String property:new String[]{"identity.pricing-publication.enabled","identity.pricing-publication.environment","customer.rollout","shipping.pilot.environment"}){
            String original=env.getProperty(property);env.setProperty(property,"INVALID");assertThrows(IllegalStateException.class,()->TariffPublicationConfiguration.enabled(env));env.setProperty(property,original);
        }
        env.setActiveProfiles("customer");assertThrows(IllegalStateException.class,()->TariffPublicationConfiguration.enabled(env));
    }
}
