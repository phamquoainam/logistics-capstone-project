package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.workflow.internal.application.port.PublicShippingReads;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PublicTrackingReadBoundaryTests {
    @Test void defaultFoundationBoundaryIsReusedAndRetainedModeNeedsTheExistingSourcePolicy(){
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:public-boundary");var foundation=mock(PublicShippingReads.class);var configuration=new PublicShippingConfiguration();
        assertSame(foundation,configuration.publicTrackingReads(source,foundation,new MockEnvironment()));
        var env=new MockEnvironment().withProperty("shipping.pilot.public-linehaul-tracking-enabled","true");
        assertThrows(IllegalStateException.class,()->configuration.publicTrackingReads(source,foundation,env));
        env.withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX").withProperty("shipping.pilot.public-tracking-enabled","true").withProperty("shipping.pilot.linehaul-source-enabled","true");
        assertNotSame(foundation,configuration.publicTrackingReads(source,foundation,env));verifyNoInteractions(foundation);
        env.setActiveProfiles("customer","identity","prod");assertThrows(IllegalStateException.class,()->configuration.publicTrackingReads(source,foundation,env));
    }

    @Test void publicDeliveryActivationNeedsAllExistingSourceGatesAndNeverChangesFoundationDefault(){
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:public-delivery-boundary");var base=mock(PublicShippingReads.class);var config=new PublicShippingConfiguration();
        var env=new MockEnvironment().withProperty("shipping.pilot.public-delivery-tracking-enabled","true");
        assertThrows(IllegalStateException.class,()->config.publicTrackingReads(source,base,env));
        env.withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX").withProperty("shipping.pilot.public-tracking-enabled","true").withProperty("shipping.pilot.linehaul-source-enabled","true").withProperty("shipping.pilot.public-linehaul-tracking-enabled","true");
        assertThrows(IllegalStateException.class,()->config.publicTrackingReads(source,base,env));
        env.withProperty("shipping.pilot.linehaul-lifecycle-source-enabled","true").withProperty("shipping.pilot.delivery-completed-source-enabled","true").withProperty("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206").withProperty("shipping.pilot.courier-pod-evidence-policy-version","1");
        assertNotSame(base,config.publicTrackingReads(source,base,env));
        env.withProperty("shipping.pilot.courier-pod-evidence-policy-version","2");assertThrows(IllegalStateException.class,()->config.publicTrackingReads(source,base,env));verifyNoInteractions(base);
    }
}
