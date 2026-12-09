package com.elogistic.backend.identity.internal.infrastructure;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit callback fixtures; these do not attest installed Native or IAM. */
class CourierNativeIdentityControlTests {
    private final UUID driver=UUID.randomUUID(),grant=UUID.randomUUID(),site=UUID.randomUUID(),session=UUID.randomUUID(),operation=UUID.randomUUID();
    private CourierNativeIdentityControl.Snapshot sample(boolean revoked){
        Instant now=Instant.now();var g=new CourierNativeIdentityControl.Grant(grant,site,"LINEHAUL_INCIDENT_REPORT",revoked?"REVOKED":"ACTIVE",revoked?2:1,now.minusSeconds(1),now.plusSeconds(60));
        var s=new CourierNativeIdentityControl.Session(session,3,now.minusSeconds(1),now.plusSeconds(60),now.plusSeconds(30),revoked?now:null);
        return new CourierNativeIdentityControl.Snapshot(now,driver,revoked?5:4,revoked?4:3,"ACTIVE","COURIER","ACTIVE","TEST",true,true,List.of(g),List.of(s),List.of(),revoked?operation:null);
    }
    @Test void foreignThreadClosedAndExpiredControlsCannotReadCredentialsOrMutate()throws Exception{
        var calls=new AtomicInteger();CourierNativeIdentityControl.Reader r=()->{calls.incrementAndGet();return sample(false);};
        var control=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),r,()->{calls.incrementAndGet();return null;},()->{calls.incrementAndGet();return operation;});
        var executor=Executors.newSingleThreadExecutor();try{assertEquals("NATIVE_IDENTITY_CONTROL_CLOSED",executor.submit(()->assertThrows(IllegalStateException.class,control::snapshot).getMessage()).get(5,TimeUnit.SECONDS));}finally{executor.shutdownNow();}
        control.close();assertThrows(IllegalStateException.class,control::customer);assertThrows(IllegalStateException.class,control::revoke);assertEquals(0,calls.get());
        try(var expired=new CourierNativeIdentityControl(driver,grant,Instant.now().minusSeconds(1),r,()->null,()->operation)){assertThrows(IllegalStateException.class,expired::snapshot);assertThrows(IllegalStateException.class,expired::revoke);}assertEquals(0,calls.get());
    }
    @Test void unavailableOrWrongPrincipalAndNoOpenNativeSessionNeverCauseARevocation()throws Exception{
        var writes=new AtomicInteger();var before=sample(false);
        var noSession=new CourierNativeIdentityControl.Snapshot(before.observedAt(),driver,4,3,"ACTIVE","COURIER","ACTIVE","TEST",true,true,before.grants(),List.of(),List.of(),null);
        try(var control=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),()->noSession,()->new CourierNativeIdentityControl.CustomerInput(driver,new CourierNativeHttpsHost.Credentials("fixture","private")),()->{writes.incrementAndGet();return operation;})){
            assertEquals("OPEN_NATIVE_SESSION_REQUIRED",assertThrows(IllegalStateException.class,control::revoke).getMessage());assertEquals("CUSTOMER_CONTROL_UNAVAILABLE",assertThrows(IllegalStateException.class,control::customer).getMessage());
        }
        try(var missing=new CourierNativeIdentityControl(driver,grant,Instant.now().plusSeconds(30),()->null,()->null,()->{writes.incrementAndGet();return operation;})){assertEquals("NATIVE_IDENTITY_SOURCE_UNAVAILABLE",assertThrows(IllegalStateException.class,missing::snapshot).getMessage());}assertEquals(0,writes.get());
    }
}
