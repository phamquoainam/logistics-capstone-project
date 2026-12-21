package com.elogistic.backend.dispatch.internal;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import javax.sql.DataSource;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationDeliveryReleaseConfigurationTests {
    private MockEnvironment policy(){return new MockEnvironment().withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
        .withProperty("shipping.pilot.station-delivery-release-enabled","true").withProperty("shipping.pilot.station-delivery-release-policy-reference","M4-STATION-DELIVERY-RELEASE-LOCAL-20261206").withProperty("shipping.pilot.station-delivery-release-policy-version","1")
        .withProperty("shipping.pilot.delivery-assignments-enabled","true").withProperty("shipping.pilot.delivery-assignments-policy-reference","M4-DELIVERY-ASSIGNMENT-LOCAL-20261206").withProperty("shipping.pilot.delivery-assignments-policy-version","1")
        .withProperty("shipping.pilot.current-delivery-facts-enabled","true").withProperty("shipping.pilot.current-delivery-facts-policy-reference","M4-CURRENT-DELIVERY-FACTS-20261206").withProperty("shipping.pilot.current-delivery-facts-policy-version","1")
        .withProperty("shipping.pilot.delivery-restrictions-enabled","true").withProperty("shipping.pilot.delivery-restrictions-policy-reference","M3-OPS09A-LOCAL-20261204").withProperty("shipping.pilot.delivery-restrictions-policy-version","1");}
    @Test void defaultOffDeniesReadWriteAndRecoveryBeforeAnyConnectionOrNativeAccess(){
        var source=mock(DataSource.class);var ops=mock(StationDeliveryRelease.OpsAccess.class);var courier=mock(StationDeliveryRelease.CourierAccess.class);
        var port=new StationDeliveryReleaseConfiguration().stationDeliveryRelease(source,new MockEnvironment());
        UUID id=UUID.randomUUID();var command=new StationDeliveryRelease.Command(new StationDeliveryRelease.Reference(id,1),StationDeliveryRelease.Operation.CONFIRM,null,true);
        for(Runnable call:new Runnable[]{()->port.opsDetail(ops,id,id,v->null),()->port.courierDetail(courier,id,v->null),
            ()->port.opsCommand(ops,id,id,command,v->null),()->port.courierCommand(courier,id,command,v->null),
            ()->port.opsRecover(ops,id,id,command,v->null),()->port.courierRecover(courier,id,command,v->null)})
            assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,assertThrows(StationDeliveryRelease.Failure.class,call::run).code());
        verifyNoInteractions(source,ops,courier);
    }
    @Test void requestedOnRequiresEveryAcceptedPolicyAndNeverProduction(){
        var source=mock(DataSource.class);var config=new StationDeliveryReleaseConfiguration();
        for(String property:new String[]{"shipping.pilot.environment","customer.rollout","shipping.pilot.station-delivery-release-policy-reference","shipping.pilot.station-delivery-release-policy-version",
            "shipping.pilot.delivery-assignments-policy-reference","shipping.pilot.delivery-assignments-policy-version","shipping.pilot.current-delivery-facts-policy-reference","shipping.pilot.current-delivery-facts-policy-version",
            "shipping.pilot.delivery-restrictions-policy-reference","shipping.pilot.delivery-restrictions-policy-version"})assertThrows(IllegalStateException.class,()->config.stationDeliveryRelease(source,policy().withProperty(property,"INVALID")),property);
        for(String property:new String[]{"shipping.pilot.delivery-assignments-enabled","shipping.pilot.current-delivery-facts-enabled","shipping.pilot.delivery-restrictions-enabled"})
            assertThrows(IllegalStateException.class,()->config.stationDeliveryRelease(source,policy().withProperty(property,"false")),property);
        for(String profile:new String[]{"production","prod"}){var env=policy();env.setActiveProfiles(profile);assertThrows(IllegalStateException.class,()->config.stationDeliveryRelease(source,env));}
        verifyNoInteractions(source);
    }
    @Test void livePolicyOrEnvironmentLossCannotReachTheDatabase(){
        var source=mock(DataSource.class);var env=policy();var port=new StationDeliveryReleaseConfiguration().stationDeliveryRelease(source,env);
        env.setProperty("shipping.pilot.environment","LOCAL");assertThrows(IllegalStateException.class,()->port.courierDetail(mock(StationDeliveryRelease.CourierAccess.class),UUID.randomUUID(),v->null));
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("shipping.pilot.current-delivery-facts-enabled","false");assertThrows(IllegalStateException.class,()->port.courierDetail(mock(StationDeliveryRelease.CourierAccess.class),UUID.randomUUID(),v->null));
        env.setProperty("shipping.pilot.current-delivery-facts-enabled","true");env.setProperty("shipping.pilot.station-delivery-release-enabled","false");
        assertEquals(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE,assertThrows(StationDeliveryRelease.Failure.class,()->port.courierDetail(mock(StationDeliveryRelease.CourierAccess.class),UUID.randomUUID(),v->null)).code());
        verifyNoInteractions(source);
    }
}
