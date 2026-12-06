package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.workflow.internal.DestinationCurrentDeliveryChecks.*;

/** Published typed-port fixtures, not authoritative assignment storage or UAT. */
class DestinationCurrentDeliveryChecksTests {
    private final UUID site=UUID.randomUUID(), account=UUID.randomUUID(), session=UUID.randomUUID(), request=UUID.randomUUID();
    private final Object resource=new Object();
    private final StationParcelReads.Binding binding=new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID());
    private DestinationDeliveryFacts.Page page=page(List.of(held(binding)),1);
    private CurrentDeliveryFacts.Result result=available(false,false);
    private boolean current=true,held=true,physicalLive,providerLive;
    private boolean bind=true,foreignResource,foreignThread,skipProjection,repeatProjection,nullView;
    private int sourceCalls,detailCalls;
    private DestinationDeliveryFacts.Access escaped;
    private final DestinationDeliveryFacts.Access access=new DestinationDeliveryFacts.Access(){
        public UUID accountId(){return account;} public UUID sessionId(){return session;}
        public UUID requestId(){return request;} public long securityVersion(){return 7;}
        public void requireCurrent(Object actual){if(actual!=resource||!current)throw new IllegalStateException("AUTHORITY_LOST");}
    };
    private final DestinationDeliveryFacts physical=new DestinationDeliveryFacts(){
        public <T>T list(Access a,UUID s,UUID p,UUID after,int limit,Function<View,T> projection){
            assertSame(access,a); assertEquals(site,s); assertEquals(50,limit);
            return issue(projection);
        }
        public <T>T detail(Access a,UUID s,UUID p,Function<View,T> projection){
            assertSame(access,a); assertEquals(site,s); assertEquals(binding.parcelId(),p); detailCalls++;
            return issue(projection);
        }
        private <T>T issue(Function<View,T> projection){
            physicalLive=true;
            try{return projection.apply(new View(){
                public Page page(){requireCurrent(resource);return page;}
                public void requireCurrent(Object actual){assertTrue(physicalLive);access.requireCurrent(actual);}
                public void requireHeld(UUID p,UUID s){
                    requireCurrent(resource);
                    if(!held||page.items().stream().noneMatch(row->p.equals(row.parcelId())&&s.equals(row.shipmentId())))throw new IllegalStateException("HELD_BINDING_LOST");
                }
            });}finally{physicalLive=false;}
        }
    };
    private final CurrentDeliveryFacts provider=new CurrentDeliveryFacts(){
        public <T>T read(DestinationDeliveryFacts.Access issued,UUID requestedSite,List<StationParcelReads.Binding> bindings,Function<View,T> projection){
            sourceCalls++; escaped=issued;
            assertEquals(site,requestedSite);assertEquals(account,issued.accountId());assertEquals(session,issued.sessionId());
            assertEquals(request,issued.requestId());assertEquals(7,issued.securityVersion());
            assertEquals(page.items().stream().map(r->new StationParcelReads.Binding(r.parcelId(),r.shipmentId())).toList(),bindings);
            if(bind)issued.requireCurrent(foreignResource?new Object():resource);
            if(skipProjection)return null;
            providerLive=true;
            var view=new View(){
                public Result result(){assertTrue(providerLive);return result;}
                public void requireCurrent(Object actual){assertTrue(providerLive);issued.requireCurrent(actual);}
                public void requireBinding(StationParcelReads.Binding supplied){assertTrue(providerLive);assertTrue(bindings.contains(supplied));}
            };
            try{
                if(foreignThread){
                    var failure=new AtomicReference<Throwable>();
                    var other=new Thread(()->{try{projection.apply(view);}catch(Throwable denied){failure.set(denied);}});
                    other.start();try{other.join();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new AssertionError(interrupted);}
                    if(failure.get() instanceof RuntimeException denied)throw denied;
                    throw new AssertionError("FOREIGN_THREAD_WAS_NOT_DENIED");
                }
                T value=projection.apply(nullView?null:view);
                if(repeatProjection)projection.apply(view);
                return value;
            }finally{providerLive=false;}
        }
    };
    private DestinationDeliveryFacts.Held held(StationParcelReads.Binding b){
        return new DestinationDeliveryFacts.Held(b.parcelId(),b.shipmentId(),1,null,null,0,"a".repeat(64),List.of());
    }
    private DestinationDeliveryFacts.Page page(List<DestinationDeliveryFacts.Held> items,long version){
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA,
            new DestinationDeliveryFacts.Site(site,"SITE","STATION","AREA",version),items,items.size(),null);
    }
    private CurrentDeliveryFacts.Available available(boolean assigned,boolean delivered){
        CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.ActiveAssignment> assignment=assigned
            ?new CurrentDeliveryFacts.Present<>(new CurrentDeliveryFacts.ActiveAssignment(UUID.randomUUID(),UUID.randomUUID(),site,1))
            :new CurrentDeliveryFacts.None<>();
        CurrentDeliveryFacts.Observation<CurrentDeliveryFacts.Delivered> terminal=delivered
            ?new CurrentDeliveryFacts.Present<>(new CurrentDeliveryFacts.Delivered(UUID.randomUUID(),UUID.randomUUID(),Instant.parse("2026-12-05T00:00:00Z")))
            :new CurrentDeliveryFacts.None<>();
        return new CurrentDeliveryFacts.Available(snapshot(site,List.of(new CurrentDeliveryFacts.ParcelFact(binding,assignment,terminal))));
    }
    private CurrentDeliveryFacts.Snapshot snapshot(UUID target,List<CurrentDeliveryFacts.ParcelFact> facts){
        return new CurrentDeliveryFacts.Snapshot(CurrentDeliveryFacts.SCHEMA,target,
            new CurrentDeliveryFacts.Source(UUID.randomUUID(),1),new CurrentDeliveryFacts.Source(UUID.randomUUID(),2),facts);
    }
    private DestinationCurrentDeliveryChecks checks(CurrentDeliveryFacts source){return new DestinationCurrentDeliveryChecks(physical,source);}
    private DestinationCurrentDeliveryChecks.Result read(){return checks(provider).list(access,site,null,null,50,Function.identity());}

    @Test void authoritativeNoneIsOnlyOneVerifiedPredicate(){
        var verified=assertInstanceOf(Verified.class,read());
        assertSame(((CurrentDeliveryFacts.Available)result).snapshot(),verified.source());
        assertEquals(List.of(new Item(binding,List.of())),verified.items());
        assertThrows(UnsupportedOperationException.class,()->verified.items().clear());
    }
    @Test void allAssignmentAndTerminalBlockersAreRetained(){
        result=available(true,false);assertEquals(List.of(Blocker.ACTIVE_ASSIGNMENT),assertInstanceOf(Verified.class,read()).items().getFirst().blockers());
        result=available(false,true);assertEquals(List.of(Blocker.TERMINAL_DELIVERY),assertInstanceOf(Verified.class,read()).items().getFirst().blockers());
        result=available(true,true);assertEquals(List.of(Blocker.ACTIVE_ASSIGNMENT,Blocker.TERMINAL_DELIVERY),assertInstanceOf(Verified.class,read()).items().getFirst().blockers());
    }
    @Test void missingProviderKeepsNonemptyAndEmptyPagesUnavailable(){
        var checks=checks(null);
        assertEquals(new Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE),checks.list(access,site,null,null,50,Function.identity()));
        page=page(List.of(),1);
        assertEquals(new Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE),checks.list(access,site,null,null,50,Function.identity()));
        assertEquals(0,sourceCalls);
    }
    @Test void emptyPageStillRequiresBothOwningSourceAttestations(){
        page=page(List.of(),1);result=new CurrentDeliveryFacts.Available(snapshot(site,List.of()));
        var verified=assertInstanceOf(Verified.class,read());assertTrue(verified.items().isEmpty());assertEquals(1,sourceCalls);
        assertNotNull(verified.source().assignmentSource());assertNotNull(verified.source().terminalDeliverySource());
    }
    @Test void everyUnavailableReasonAndNullResultStayUnavailable(){
        for(var reason:CurrentDeliveryFacts.UnavailableReason.values()){
            result=new CurrentDeliveryFacts.Unavailable(reason);assertEquals(new Unavailable(reason),read());
        }
        result=null;assertEquals(new Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_INCOMPLETE),read());
    }
    @Test void foreignSiteAndMismatchedBindingsAreDenied(){
        result=new CurrentDeliveryFacts.Available(snapshot(UUID.randomUUID(),List.of()));
        assertThrows(IllegalArgumentException.class,this::read);
        result=new CurrentDeliveryFacts.Available(snapshot(site,List.of()));
        assertThrows(IllegalArgumentException.class,this::read);
    }
    @Test void callbackBeforeIssuedResourceValidationIsDenied(){bind=false;assertThrows(IllegalStateException.class,this::read);}
    @Test void foreignTransactionResourceIsDenied(){foreignResource=true;assertThrows(IllegalStateException.class,this::read);}
    @Test void foreignThreadCannotEnterProjection(){foreignThread=true;assertThrows(IllegalStateException.class,this::read);}
    @Test void lateAuthorityOrHolderLossDeniesEvenUnavailableResults(){
        result=new CurrentDeliveryFacts.Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE);
        assertThrows(IllegalStateException.class,()->checks(provider).list(access,site,null,null,50,r->{current=false;return r;}));
        current=true;
        assertThrows(IllegalStateException.class,()->checks(provider).list(access,site,null,null,50,r->{held=false;return r;}));
    }
    @Test void sourceOrPhysicalPageChangesCannotEscapeProjection(){
        assertThrows(IllegalStateException.class,()->checks(provider).list(access,site,null,null,50,r->{result=new CurrentDeliveryFacts.Unavailable(CurrentDeliveryFacts.UnavailableReason.SOURCE_STALE);return r;}));
        result=available(false,false);
        assertThrows(IllegalStateException.class,()->checks(provider).list(access,site,null,null,50,r->{page=page(page.items(),2);return r;}));
    }
    @Test void escapedIssuedAccessExpiresWithTheRead(){
        read();assertThrows(IllegalStateException.class,()->escaped.requireCurrent(resource));assertThrows(IllegalStateException.class,()->escaped.accountId());
    }
    @Test void duplicatePhysicalParcelIsDeniedBeforeCallingSource(){
        page=page(List.of(held(binding),held(new StationParcelReads.Binding(binding.parcelId(),UUID.randomUUID()))),1);
        assertThrows(IllegalStateException.class,this::read);assertEquals(0,sourceCalls);
    }
    @Test void providerMustInvokeTheProjectionExactlyOnce(){
        skipProjection=true;assertThrows(IllegalStateException.class,this::read);
        skipProjection=false;repeatProjection=true;assertThrows(IllegalStateException.class,this::read);
    }
    @Test void detailUsesTheSameIssuedNativeCallerAndExactBinding(){
        var verified=assertInstanceOf(Verified.class,checks(provider).detail(access,site,binding.parcelId(),Function.identity()));
        assertEquals(1,detailCalls);assertEquals(binding,verified.items().getFirst().binding());
    }
    @Test void missingSourceViewCannotReachProjection(){nullView=true;assertThrows(IllegalStateException.class,this::read);}
}
