package com.elogistic.backend.identity.internal;

import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class IamOnboardingConfigurationTests {
    private MockEnvironment environment(){var e=new MockEnvironment();e.setActiveProfiles("identity","postgres");return e.withProperty("identity.iam-onboarding.enabled","true").withProperty("customer.rollout","SANDBOX").withProperty("identity.admin-dashboard.environment","TEST");}
    @Test void defaultOffAndNoDeliveryWithoutOnboarding(){assertFalse(ProductionIamOnboardingConfiguration.enabled(new MockEnvironment()));assertThrows(IllegalStateException.class,()->ProductionIamOnboardingConfiguration.enabled(new MockEnvironment().withProperty("identity.iam-onboarding.delivery-enabled","true")));}
    @Test void exactFlagsAndLocalTestProfilesFailClosed(){assertTrue(ProductionIamOnboardingConfiguration.enabled(environment()));for(String profile:new String[]{"prod","production","demo","migration"}){var e=environment();e.addActiveProfile(profile);assertThrows(IllegalStateException.class,()->ProductionIamOnboardingConfiguration.enabled(e));}assertThrows(IllegalStateException.class,()->ProductionIamOnboardingConfiguration.enabled(environment().withProperty("identity.iam-onboarding.enabled","TRUE")));}
    @Test void environmentAndForwardedTrustCannotBeLabelsForProduction(){for(String key:new String[]{"customer.rollout","identity.admin-dashboard.environment","server.forward-headers-strategy"})assertThrows(IllegalStateException.class,()->ProductionIamOnboardingConfiguration.enabled(environment().withProperty(key,"unsafe")));}
}
