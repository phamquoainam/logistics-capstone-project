package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryAssignmentConfigurationTests {
    private MockEnvironment policy(){return new MockEnvironment()
        .withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
        .withProperty("shipping.pilot.delivery-assignments-enabled","true")
        .withProperty("shipping.pilot.delivery-assignments-policy-reference","M4-DELIVERY-ASSIGNMENT-LOCAL-20261206")
        .withProperty("shipping.pilot.delivery-assignments-policy-version","1")
        .withProperty("shipping.pilot.current-delivery-facts-enabled","true")
        .withProperty("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206")
        .withProperty("shipping.pilot.current-delivery-facts-policy-version","1");}
    @Test void defaultOffCannotAcquireAConnectionOrAuthorizeARead(){
        var source=mock(DataSource.class);var bean=new DeliveryAssignmentConfiguration().deliveryAssignments(source,new MockEnvironment());
        var error=assertThrows(DeliveryAssignments.Failure.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,error.code());verifyNoInteractions(source);
        var candidates=new DeliveryAssignmentConfiguration().deliveryAssignmentCandidates(source,new MockEnvironment());
        assertEquals(DeliveryAssignments.Code.ASSIGNMENT_UNAVAILABLE,assertThrows(DeliveryAssignments.Failure.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25)).code());verifyNoInteractions(source);
    }
    @Test void requestedOnInvalidPolicyOrProductionProfileFailsAtRegistration(){
        var source=mock(DataSource.class);var config=new DeliveryAssignmentConfiguration();
        for(String key:new String[]{"shipping.pilot.delivery-assignments-policy-reference","shipping.pilot.delivery-assignments-policy-version","shipping.pilot.current-delivery-facts-policy-reference","shipping.pilot.current-delivery-facts-policy-version","shipping.pilot.environment","customer.rollout"}){
            var env=policy().withProperty(key,"INVALID");assertThrows(IllegalStateException.class,()->config.deliveryAssignments(source,env),key);
            assertThrows(IllegalStateException.class,()->config.deliveryAssignmentCandidates(source,env),key);
        }
        var env=policy();env.setActiveProfiles("production");assertThrows(IllegalStateException.class,()->config.deliveryAssignments(source,env));verifyNoInteractions(source);
        assertThrows(IllegalStateException.class,()->config.deliveryAssignmentCandidates(source,env));
    }
    @Test void livePolicyAndEnvironmentLossFailBeforeDatabaseAccess(){
        var source=mock(DataSource.class);var env=policy();var config=new DeliveryAssignmentConfiguration();var bean=config.deliveryAssignments(source,env);var candidates=config.deliveryAssignmentCandidates(source,env);
        env.setProperty("shipping.pilot.environment","LOCAL");
        assertThrows(IllegalStateException.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));
        assertThrows(IllegalStateException.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25));
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("shipping.pilot.current-delivery-facts-enabled","false");
        assertThrows(IllegalStateException.class,()->bean.courierList(mock(DeliveryAssignments.CourierAccess.class),null,25));verifyNoInteractions(source);
        assertThrows(IllegalStateException.class,()->candidates.list(mock(DeliveryAssignments.OpsAccess.class),java.util.UUID.randomUUID(),null,25));verifyNoInteractions(source);
    }
}
