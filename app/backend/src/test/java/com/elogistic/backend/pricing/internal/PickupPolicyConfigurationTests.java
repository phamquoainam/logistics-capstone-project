package com.elogistic.backend.pricing.internal;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class PickupPolicyConfigurationTests {
    private final PilotPricingConfiguration config = new PilotPricingConfiguration();

    private MockEnvironment candidate() {
        var env = new MockEnvironment();
        env.setActiveProfiles("customer","identity");
        return env.withProperty("shipping.pilot.environment","TEST")
                .withProperty("shipping.pilot.pickup-enabled","true")
                .withProperty("identity.admin-dashboard.environment","TEST")
                .withProperty("customer.rollout","SANDBOX")
                .withProperty("shipping.pilot.current-delivery-facts-enabled","true")
                .withProperty("shipping.pilot.delivery-restrictions-enabled","true")
                .withProperty("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204")
                .withProperty("shipping.pilot.delivery-restrictions-policy-version","1")
                .withProperty("shipping.pilot.pickup-policy-version","version")
                .withProperty("shipping.pilot.pickup-tariff-version","tariff")
                .withProperty("shipping.pilot.pickup-surcharge-vnd","0")
                .withProperty("shipping.pilot.pickup-effective-from","2027-01-01T00:00:00Z")
                .withProperty("shipping.pilot.pickup-effective-to","2027-02-01T00:00:00Z");
    }

    @Test void noImplicitFreeRateOrUnboundedValidity() {
        var policy = config.pickupPolicy(candidate());
        assertEquals("version",policy.version());
        assertEquals(0,policy.surchargeVnd());
        assertThrows(IllegalStateException.class,() -> config.pickupPolicy(candidate()
                .withProperty("shipping.pilot.pickup-surcharge-vnd","1")));
        assertThrows(IllegalArgumentException.class,() -> config.pickupPolicy(candidate()
                .withProperty("shipping.pilot.pickup-effective-to","2027-01-01T00:00:00Z")));
        assertThrows(IllegalArgumentException.class,() -> config.pickupPolicy(candidate()
                .withProperty("shipping.pilot.pickup-policy-version"," ")));
    }

    @Test void missingPrerequisiteOrMixedEnvironmentCannotEnablePickup() {
        for (String flag : new String[]{"pickup-enabled","delivery-restrictions-enabled","current-delivery-facts-enabled"})
            assertThrows(IllegalStateException.class,() -> config.pickupPolicy(candidate()
                    .withProperty("shipping.pilot."+flag,"false")));
        for (String profile : new String[]{"prod","production"}) {
            var env = candidate();
            env.addActiveProfile(profile);
            assertThrows(IllegalStateException.class,() -> config.pickupPolicy(env));
        }
        assertThrows(IllegalStateException.class,() -> config.pickupPolicy(candidate()
                .withProperty("identity.admin-dashboard.environment","LOCAL")));
    }
}
