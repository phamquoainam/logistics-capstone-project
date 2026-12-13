package com.elogistic.backend.orders.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Configuration boundary fixtures only, not Booking or source producer acceptance. */
class TerminalDeliveryActivationPolicyTests {
    private static final String ENABLED="shipping.pilot.current-delivery-facts-enabled";
    private static final String REFERENCE="shipping.pilot.current-delivery-facts-policy-reference";
    private static final String VERSION="shipping.pilot.current-delivery-facts-policy-version";
    private MockEnvironment valid() {
        return new MockEnvironment().withProperty("shipping.pilot.environment","LOCAL")
            .withProperty("customer.rollout","SANDBOX").withProperty(ENABLED,"true")
            .withProperty(REFERENCE,"M4-CURRENT-DELIVERY-FACTS-20261206").withProperty(VERSION,"1");
    }
    @Test void disabledFeaturePreservesExistingBookingWithoutSourceMutation() {
        var env=valid().withProperty(ENABLED,"false");var source=mock(DataSource.class);
        new TerminalDeliveryConfiguration().terminalDeliveryFacts(source,env)
            .initializeFresh(UUID.randomUUID(),UUID.randomUUID(),view->fail("Disabled source must not initialize"));
        verifyNoInteractions(source);
    }
    @Test void requestedSourceWithMissingPolicyCannotSilentlySkipMandatoryInitialization() {
        var env=valid().withProperty(REFERENCE,"");var source=mock(DataSource.class);
        assertThrows(IllegalStateException.class,()->new TerminalDeliveryConfiguration().terminalDeliveryFacts(source,env)
            .initializeFresh(UUID.randomUUID(),UUID.randomUUID(),view->{}));
        verifyNoInteractions(source);
    }
    @Test void requestedSourceRejectsWrongVersionAndOutsideApprovedScope() {
        for(var env:new MockEnvironment[]{valid().withProperty(VERSION,"2"),
            valid().withProperty("shipping.pilot.environment","PRODUCTION"),
            valid().withProperty("customer.rollout","PRODUCTION"),valid().withProperty("spring.profiles.active","prod")}) {
            if("prod".equals(env.getProperty("spring.profiles.active")))env.setActiveProfiles("prod");
            var source=mock(DataSource.class);
            assertThrows(IllegalStateException.class,()->new TerminalDeliveryConfiguration().terminalDeliveryFacts(source,env)
                .initializeFresh(UUID.randomUUID(),UUID.randomUUID(),view->{}));
            verifyNoInteractions(source);
        }
    }
}
