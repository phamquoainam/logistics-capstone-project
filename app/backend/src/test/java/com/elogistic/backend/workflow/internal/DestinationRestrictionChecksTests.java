package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.orders.api.DeliveryRestrictionReads.*;

/** Scoped consumer contract tests; stubs do not establish genuine producer/UAT readiness. */
class DestinationRestrictionChecksTests {
    private static final Policy POLICY=new Policy("M3-OPS09A-LOCAL-20261204","1");
    private static final StationParcelReads.Binding BINDING=new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());
    private static final Check CLEAR=new Check(Disposition.CLEAR,Reason.NONE);
    private static final Check NA=new Check(Disposition.NOT_APPLICABLE,Reason.NOT_APPLICABLE_BY_POLICY);
    private final Object resource=new Object();
    private boolean current=true,held=true,inside=false;
    private final StationParcelReads.Access access=new StationParcelReads.Access(){
        public void requireCurrent(Object actual){if(actual!=resource||!current)throw new IllegalStateException("CURRENT_AUTHORITY_LOST");}
        public void requireHeld(StationParcelReads.Binding binding){if(!current||!BINDING.equals(binding)||!held)throw new IllegalStateException("CURRENT_HOLDER_LOST");}
    };
    private static Snapshot snapshot(StationParcelReads.Binding binding,Policy policy,Check restriction,Check hold,Check cancellation,Check returns){
        return new Snapshot(binding,UUID.randomUUID(),7,policy,restriction,hold,cancellation,returns);
    }
    private static Snapshot clear(){return snapshot(BINDING,POLICY,CLEAR,CLEAR,CLEAR,CLEAR);}
    private DeliveryRestrictionReads source(DeliveryRestrictionReads.Result result){
        return new DeliveryRestrictionReads(){
            public <T>T read(StationParcelReads.Access supplied,StationParcelReads.Binding binding,Function<View,T> projection){
                assertEquals(BINDING,binding);assertFalse(inside);supplied.requireCurrent(resource);supplied.requireHeld(binding);inside=true;
                try{return projection.apply(new View(){
                    public DeliveryRestrictionReads.Result result(){assertTrue(inside);return result;}
                    public void requireCurrent(Object actual){assertTrue(inside);supplied.requireCurrent(actual);supplied.requireHeld(binding);}
                });}finally{inside=false;}
            }
        };
    }
    private DestinationRestrictionChecks.Result read(DeliveryRestrictionReads.Result result){
        return new DestinationRestrictionChecks(source(result),POLICY).read(access,BINDING,a->{assertTrue(inside);return a;});
    }
    @Test void completeExactSourceIsOnlyOneVerifiedPredicateInsideLiveCallback(){
        var original=clear();var result=assertInstanceOf(DestinationRestrictionChecks.Verified.class,read(new Available(original)));
        assertSame(original,result.source());assertTrue(result.blockers().isEmpty());assertFalse(inside);
    }
    @ParameterizedTest @EnumSource(UnavailableReason.class)
    void everyUnavailableReasonStaysUnavailable(UnavailableReason reason){
        assertEquals(new DestinationRestrictionChecks.Unavailable(reason),read(new DeliveryRestrictionReads.Unavailable(reason)));
    }
    @Test void missingProviderAndPolicyNeverCreateACompleteSource(){
        assertEquals(new DestinationRestrictionChecks.Unavailable(UnavailableReason.SOURCE_UNAVAILABLE),
            new DestinationRestrictionChecks(null,POLICY).read(access,BINDING,Function.identity()));
        var invoked=new AtomicBoolean();var provider=new DeliveryRestrictionReads(){
            public <T>T read(StationParcelReads.Access a,StationParcelReads.Binding b,Function<View,T> p){invoked.set(true);throw new AssertionError();}
        };
        assertEquals(new DestinationRestrictionChecks.Unavailable(UnavailableReason.POLICY_UNAVAILABLE),
            new DestinationRestrictionChecks(provider,null).read(access,BINDING,Function.identity()));
        assertFalse(invoked.get());
    }
    @Test void allFourIndependentBlockersAreRetained(){
        var original=snapshot(BINDING,POLICY,new Check(Disposition.BLOCKING,Reason.ACTIVE_RESTRICTION),
            new Check(Disposition.BLOCKING,Reason.ACTIVE_HOLD),new Check(Disposition.BLOCKING,Reason.EFFECTIVE_CANCELLATION),
            new Check(Disposition.BLOCKING,Reason.ACTIVE_RETURN));
        var result=assertInstanceOf(DestinationRestrictionChecks.Verified.class,read(new Available(original)));
        assertEquals(List.of(Reason.ACTIVE_RESTRICTION,Reason.ACTIVE_HOLD,Reason.EFFECTIVE_CANCELLATION,Reason.ACTIVE_RETURN),result.blockers());
        assertThrows(UnsupportedOperationException.class,()->result.blockers().clear());
    }
    @Test void policyBlockingPendingCancellationIsNotLost(){
        var original=snapshot(BINDING,POLICY,CLEAR,CLEAR,new Check(Disposition.BLOCKING,Reason.BLOCKING_PENDING_CANCELLATION),CLEAR);
        assertEquals(List.of(Reason.BLOCKING_PENDING_CANCELLATION),assertInstanceOf(DestinationRestrictionChecks.Verified.class,read(new Available(original))).blockers());
    }
    @Test void incompatibleDimensionCannotBecomeVerified(){
        var original=snapshot(BINDING,POLICY,new Check(Disposition.BLOCKING,Reason.ACTIVE_HOLD),CLEAR,CLEAR,CLEAR);
        assertEquals(new DestinationRestrictionChecks.Unavailable(UnavailableReason.SOURCE_INCOMPLETE),read(new Available(original)));
    }
    @Test void foreignBindingDeniesWholeReadBeforeProjection(){
        var invoked=new AtomicBoolean();var foreign=snapshot(new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),POLICY,CLEAR,CLEAR,CLEAR,CLEAR);
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(source(new Available(foreign)),POLICY)
            .read(access,BINDING,a->{invoked.set(true);return a;}));assertFalse(invoked.get());
    }
    @Test void otherPolicyOrRevisionCannotClearTheCurrentPolicy(){
        for(var policy:List.of(new Policy("UNSUPPORTED","1"),new Policy(POLICY.reference(),"2"))){
            assertEquals(new DestinationRestrictionChecks.Unavailable(UnavailableReason.POLICY_INCOMPATIBLE),
                read(new Available(snapshot(BINDING,policy,CLEAR,CLEAR,CLEAR,CLEAR))));
        }
    }
    @Test void explicitNotApplicableRequiresTheSameCompletePolicySource(){
        var original=snapshot(BINDING,POLICY,NA,NA,NA,NA);
        assertSame(original,assertInstanceOf(DestinationRestrictionChecks.Verified.class,read(new Available(original))).source());
        assertEquals(new DestinationRestrictionChecks.Unavailable(UnavailableReason.SOURCE_INCOMPLETE),read(null));
    }
    @Test void authorityLostDuringProjectionPreventsReturningTheResult(){
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(source(new Available(clear())),POLICY)
            .read(access,BINDING,a->{current=false;return a;}));
    }
    @Test void holderLostEvenOnUnavailableBranchPreventsReturningTheResult(){
        assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(null,POLICY)
            .read(access,BINDING,a->{held=false;return a;}));
    }
    @Test void unboundOrForeignPhysicalResourceCannotReachProjection(){
        var invoked=new AtomicBoolean();
        for(boolean bind:List.of(false,true)){
            var provider=new DeliveryRestrictionReads(){
                public <T>T read(StationParcelReads.Access a,StationParcelReads.Binding b,Function<View,T> p){
                    if(bind)a.requireCurrent(new Object());
                    return p.apply(new View(){
                        public DeliveryRestrictionReads.Result result(){return new Available(clear());}
                        public void requireCurrent(Object actual){a.requireCurrent(actual);}
                    });
                }
            };
            assertThrows(IllegalStateException.class,()->new DestinationRestrictionChecks(provider,POLICY)
                .read(access,BINDING,a->{invoked.set(true);return a;}));assertFalse(invoked.get());
        }
    }
}
