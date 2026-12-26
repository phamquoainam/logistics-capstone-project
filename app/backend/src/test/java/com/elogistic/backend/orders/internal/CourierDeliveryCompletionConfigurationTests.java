package com.elogistic.backend.orders.internal;

import com.elogistic.backend.orders.api.*;
import javax.sql.DataSource;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CourierDeliveryCompletionConfigurationTests {
    private static org.springframework.beans.factory.ObjectProvider<com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery> missingFailures(){
        return new org.springframework.beans.factory.support.DefaultListableBeanFactory().getBeanProvider(
                com.elogistic.backend.orders.internal.infrastructure.JdbcFailedDelivery.class);
    }
    private MockEnvironment accepted(){var env=new MockEnvironment();env.setActiveProfiles("customer","identity","postgres");return env
        .withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
        .withProperty("shipping.pilot.courier-pod-evidence-policy-reference","M4-COURIER-POD-LOCAL-20261206")
        .withProperty("shipping.pilot.courier-pod-evidence-policy-version","1")
        .withProperty("shipping.pilot.courier-delivery-completions-enabled","true")
        .withProperty("shipping.pilot.delivery-completed-source-enabled","true")
        .withProperty("shipping.pilot.station-delivery-release-enabled","true")
        .withProperty("shipping.pilot.station-delivery-release-policy-reference","M4-STATION-DELIVERY-RELEASE-LOCAL-20261206")
        .withProperty("shipping.pilot.station-delivery-release-policy-version","1")
        .withProperty("shipping.pilot.current-delivery-facts-enabled","true")
        .withProperty("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206")
        .withProperty("shipping.pilot.current-delivery-facts-policy-version","1")
        .withProperty("shipping.pilot.delivery-restrictions-enabled","true")
        .withProperty("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204")
        .withProperty("shipping.pilot.delivery-restrictions-policy-version","1");}
    @Test void defaultOffContextRegistersSingleUnavailablePortsWithoutExternalEffects(){
        var source=mock(DataSource.class);
        try(var c=new AnnotationConfigApplicationContext()){
            c.getEnvironment().setActiveProfiles("customer","identity","postgres");c.registerBean(DataSource.class,()->source);c.register(CourierDeliveryCompletionConfiguration.class);c.refresh();
            assertEquals(1,c.getBeansOfType(CourierPodExpiryReads.class).size());assertThrows(CourierPodExpiryReads.Unavailable.class,()->c.getBean(CourierPodExpiryReads.class).due(null,1));
            assertEquals(1,c.getBeansOfType(CourierDeliveryCompletions.class).size());assertEquals(1,c.getBeansOfType(CompletedDeliveryOccurrences.class).size());
            assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->c.getBean(CompletedDeliveryOccurrences.class).read(0,1));
            assertThrows(CourierDeliveryCompletions.Failure.class,()->c.getBean(CourierDeliveryCompletions.class).detail(null,new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),v->null));
            verifyNoInteractions(source);
        }
    }
    @Test void retainedReadActivationIsIndependentFromStoppedPhysicalWrites(){
        var env=accepted();assertTrue(CourierDeliveryCompletionConfiguration.active(env,"TEST",true));assertTrue(CourierDeliveryCompletionConfiguration.active(env,"TEST",false));
        env.withProperty("shipping.pilot.courier-delivery-completions-enabled","false").withProperty("shipping.pilot.station-delivery-release-enabled","false");
        assertFalse(CourierDeliveryCompletionConfiguration.active(env,"TEST",true));assertTrue(CourierDeliveryCompletionConfiguration.active(env,"TEST",false));
        env.withProperty("shipping.pilot.delivery-completed-source-enabled","false");assertFalse(CourierDeliveryCompletionConfiguration.active(env,"TEST",false));
    }
    @Test void unsupportedEnvironmentPolicyAndExpiredActivationFailBeforeDatabaseUse(){
        var source=mock(DataSource.class);var config=new CourierDeliveryCompletionConfiguration();
        for(var env:new MockEnvironment[]{accepted().withProperty("shipping.pilot.environment","PRODUCTION"),accepted().withProperty("customer.rollout","PRODUCTION"),accepted().withProperty("shipping.pilot.courier-pod-evidence-policy-version","2"),accepted().withProperty("shipping.pilot.station-delivery-release-policy-reference","foreign")})
            assertThrows(IllegalStateException.class,()->config.courierDeliveryCompletions(source,env,missingFailures()));
        assertThrows(IllegalStateException.class,()->config.courierDeliveryCompletions(source,
                accepted().withProperty("shipping.pilot.courier-failure-enabled","true"),missingFailures()));
        var prod=accepted();prod.setActiveProfiles("customer","identity","postgres","prod");assertThrows(IllegalStateException.class,()->config.completedDeliveryOccurrences(source,prod));
        var env=accepted();var port=config.courierDeliveryCompletions(source,env,missingFailures());env.withProperty("shipping.pilot.environment","LOCAL");
        assertThrows(CourierDeliveryCompletions.Failure.class,()->port.detail(null,new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),v->null));verifyNoInteractions(source);
    }
    @Test void reservationLifetimeIsBoundedAndNoReaderActivationCanAuthorizeWrites(){
        var source=mock(DataSource.class);var config=new CourierDeliveryCompletionConfiguration();
        for(String ttl:List.of("0","999","300001","-1"))assertThrows(IllegalArgumentException.class,()->config.courierDeliveryCompletions(source,accepted().withProperty("shipping.pilot.courier-pod-reservation-ttl-ms",ttl),missingFailures()));
        var env=accepted().withProperty("shipping.pilot.courier-delivery-completions-enabled","false");var port=config.courierDeliveryCompletions(source,env,missingFailures());
        assertThrows(CourierDeliveryCompletions.Failure.class,()->port.detail(null,new CourierDeliveryCompletions.Reference(UUID.randomUUID(),1),new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),v->null));verifyNoInteractions(source);
    }
    @Test void expiryMetadataActivationIsIndependentAndNeverCreatesWorkerAuthorityByDefault(){
        var source=mock(DataSource.class);var config=new CourierDeliveryCompletionConfiguration();
        var env=accepted().withProperty("shipping.pilot.courier-delivery-completions-enabled","false").withProperty("shipping.pilot.delivery-completed-source-enabled","false");
        assertThrows(CourierPodExpiryReads.Unavailable.class,()->config.courierPodExpiryReads(source,env).due(null,1));
        assertThrows(IllegalStateException.class,()->config.courierPodExpiryReads(source,env.withProperty("shipping.pilot.courier-pod-retention-source-enabled","true").withProperty("shipping.pilot.courier-pod-evidence-policy-version","foreign")));
        verifyNoInteractions(source);
    }
}
