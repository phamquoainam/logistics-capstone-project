package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static com.elogistic.backend.orders.api.DeliveryRestrictionReads.*;
import static org.junit.jupiter.api.Assertions.*;

/** Issued-proof consumer tests; fixtures do not establish native empty-page UAT. */
class DestinationRestrictionAvailabilityChecksTests {
    private static final Policy POLICY=new Policy("M3-OPS09A-LOCAL-20261204","1");
    private static final SourceAvailable AVAILABLE=new SourceAvailable(SCHEMA,POLICY);
    private final Object resource=new Object();
    private boolean current=true,sourceCurrent=true,inside=false;
    private final StationParcelReads.Access access=new StationParcelReads.Access(){
        public void requireCurrent(Object actual){
            if(actual!=resource||!current)throw new IllegalStateException("CURRENT_AUTHORITY_LOST");
        }
        public void requireHeld(StationParcelReads.Binding binding){
            throw new AssertionError("EMPTY_PAGE_HAS_NO_HELD_BINDING");
        }
    };
    private DeliveryRestrictionReads provider(Availability result,int binding){
        return new DeliveryRestrictionReads(){
            public <T>T read(StationParcelReads.Access a,StationParcelReads.Binding b,Function<View,T> p){
                throw new AssertionError("NO_FAKE_PARCEL_READ");
            }
            public <T>T readAvailability(StationParcelReads.Access a,Function<AvailabilityView,T> p){
                if(binding==4)CompletableFuture.runAsync(()->a.requireCurrent(resource)).join();
                if(binding!=0)a.requireCurrent(binding==2?new Object():resource);
                if(binding==3)a.requireCurrent(new Object());
                if(binding==5)a.requireHeld(new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()));
                inside=true;
                try{return p.apply(new AvailabilityView(){
                    private void live(){if(!inside||!sourceCurrent)throw new IllegalStateException("SOURCE_EXPIRED");}
                    public Availability result(){live();return result;}
                    public void requireCurrent(Object actual){live();a.requireCurrent(actual);}
                });}finally{inside=false;}
            }
        };
    }
    private DeliveryRestrictionReads provider(Availability result){return provider(result,1);}
    @Test void emptyIssuedPageAttestsSourceWithoutInventingAHeldBinding(){
        assertSame(AVAILABLE,new DestinationRestrictionChecks(provider(AVAILABLE),POLICY)
            .readAvailability(access,result->{assertTrue(inside);return result;}));
        assertFalse(inside);
    }
    @ParameterizedTest @EnumSource(UnavailableReason.class)
    void everyUnavailableReasonRemainsUnavailable(UnavailableReason reason){
        var absent=new SourceUnavailable(reason);
        assertEquals(absent,new DestinationRestrictionChecks(provider(absent),POLICY)
            .readAvailability(access,Function.identity()));
    }
    @Test void missingProviderPolicyAndLegacyImplementationNeverAssertAvailability(){
        var projected=new AtomicBoolean();Function<Availability,Availability> projection=result->{projected.set(true);return result;};
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(null,POLICY).readAvailability(access,projection));
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(provider(AVAILABLE),null).readAvailability(access,projection));
        var legacy=new DeliveryRestrictionReads(){
            public <T>T read(StationParcelReads.Access a,StationParcelReads.Binding b,Function<View,T> p){throw new AssertionError();}
        };
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(legacy,POLICY).readAvailability(access,projection));
        assertFalse(projected.get());
    }
    @Test void otherPolicyAndNullResultCannotAttestTheRequestedPolicy(){
        for(var policy:new Policy[]{new Policy("OTHER","1"),new Policy(POLICY.reference(),"2")})
            assertEquals(new SourceUnavailable(UnavailableReason.POLICY_INCOMPATIBLE),
                new DestinationRestrictionChecks(provider(new SourceAvailable(SCHEMA,policy)),POLICY)
                    .readAvailability(access,Function.identity()));
        assertEquals(new SourceUnavailable(UnavailableReason.SOURCE_INCOMPLETE),
            new DestinationRestrictionChecks(provider(null),POLICY).readAvailability(access,Function.identity()));
    }
    @Test void unboundForeignAndReplacedPhysicalResourcesDenyBeforeProjection(){
        for(int binding:new int[]{0,2,3}){
            var projected=new AtomicBoolean();
            assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(provider(AVAILABLE,binding),POLICY)
                .readAvailability(access,result->{projected.set(true);return result;}));
            assertFalse(projected.get());
        }
    }
    @Test void revokedAuthorityPreventsReturningAvailableAndUnavailableResults(){
        for(var result:new Availability[]{AVAILABLE,new SourceUnavailable(UnavailableReason.SOURCE_UNAVAILABLE)}){
            current=true;
            assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(provider(result),POLICY)
                .readAvailability(access,value->{current=false;return value;}));
        }
    }
    @Test void sourceInvalidationDuringProjectionPreventsReturningTheResult(){
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(provider(AVAILABLE),POLICY)
            .readAvailability(access,result->{sourceCurrent=false;return result;}));
    }
    @Test void availabilityProviderCannotInventABindingOrChangeThread(){
        for(int binding:new int[]{4,5}){
            var projected=new AtomicBoolean();
            assertThrows(RuntimeException.class,()->new DestinationRestrictionChecks(provider(AVAILABLE,binding),POLICY)
                .readAvailability(access,result->{projected.set(true);return result;}));
            assertFalse(projected.get());
        }
    }
}
