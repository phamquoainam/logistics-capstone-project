package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import java.time.Instant;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.*;
import java.util.*;
import java.util.function.Function;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Pure source-join fixtures: mock views do not issue native authority or prove PG currentness. */
class LinehaulRerouteSourcesTests {
    private final StationNetworkRoutes network=mock(StationNetworkRoutes.class);
    private final StationParcelRoutingReads routing=mock(StationParcelRoutingReads.class);
    private final DeliveryRestrictionReads restrictions=mock(DeliveryRestrictionReads.class);
    private final LinehaulReroutes.TripView view=mock(LinehaulReroutes.TripView.class);
    private final List<StationParcelReads.Binding> observed=new ArrayList<>();
    private static UUID id(int n){return UUID.fromString((n%2==0?"80000000":"00000000")+"-0000-4000-8000-"+String.format("%012d",n));}
    private LinehaulRerouteSources workflow(){return new LinehaulRerouteSources(mock(OperationalStaffAdmission.class),mock(LinehaulReroutes.class),routing,restrictions,network);}
    private static StationParcelRoutingReads.BookedRouting booked(StationParcelReads.Binding b){return new StationParcelRoutingReads.BookedRouting(b.parcelId(),b.shipmentId(),"ROAD_STANDARD","DATASET-1","AREA-A","AREA-B","INTER","DROP-01");}
    private static DeliveryRestrictionReads.Snapshot snapshot(StationParcelReads.Binding b,boolean blocked){
        var clear=new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.CLEAR,DeliveryRestrictionReads.Reason.NONE);
        var hold=blocked?new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.BLOCKING,DeliveryRestrictionReads.Reason.ACTIVE_HOLD):clear;
        return new DeliveryRestrictionReads.Snapshot(b,id(900),1,new DeliveryRestrictionReads.Policy("EXPLICIT-SOURCE-POLICY","1"),clear,hold,clear,clear);
    }
    @SuppressWarnings("unchecked") private List<StationParcelReads.Binding> fixture(int size){
        var bindings=new ArrayList<StationParcelReads.Binding>();var cargo=new ArrayList<LinehaulReroutes.Cargo>();
        for(int n=size;n>0;n--){var b=new StationParcelReads.Binding(id(n),id(500+n));bindings.add(b);cargo.add(new LinehaulReroutes.Cargo(b.parcelId(),b.shipmentId(),1,LinehaulReroutes.HolderKind.SITE,"ST-01",null,null));}
        var context=mock(LinehaulReroutes.Context.class);when(context.cargo()).thenReturn(cargo);when(view.context()).thenReturn(context);
        when(routing.bookedForTrip(any(),anyList())).thenAnswer(x->{List<StationParcelReads.Binding> batch=x.getArgument(1);return batch.stream().map(LinehaulRerouteSourcesTests::booked).toList();});
        doAnswer(x->{
            StationParcelReads.Binding b=x.getArgument(1);observed.add(b);var restrictionView=mock(DeliveryRestrictionReads.View.class);
            when(restrictionView.result()).thenReturn(new DeliveryRestrictionReads.Available(snapshot(b,false)));
            return ((Function<DeliveryRestrictionReads.View,Object>)x.getArgument(2)).apply(restrictionView);
        }).when(restrictions).readForTrip(any(),any(),any());return bindings;
    }
    private static void denied(LinehaulReroutes.Code code,org.junit.jupiter.api.function.Executable work){assertEquals(code,assertThrows(LinehaulReroutes.Failure.class,work).code());}
    @Test void completeTwoHundredParcelLoadUsesBoundedBatchesAndUnsignedPgLockOrder(){
        fixture(200);var result=workflow().resolve(view);assertEquals(200,result.parcels().size());assertEquals(200,observed.size());assertEquals(200,new HashSet<>(observed).size());
        for(int i=1;i<observed.size();i++){
            UUID before=observed.get(i-1).parcelId(),after=observed.get(i).parcelId();
            int high=Long.compareUnsigned(before.getMostSignificantBits(),after.getMostSignificantBits());
            assertTrue(high<0||high==0&&Long.compareUnsigned(before.getLeastSignificantBits(),after.getLeastSignificantBits())<0);
        }
        var batches=org.mockito.ArgumentCaptor.forClass(List.class);
        verify(routing,times(2)).bookedForTrip(any(),batches.capture());assertEquals(List.of(100,100),batches.getAllValues().stream().map(List::size).toList());
        assertThrows(UnsupportedOperationException.class,()->result.parcels().clear());
        assertEquals(observed.stream().map(StationParcelReads.Binding::parcelId).toList(),result.parcels().stream().map(f->f.booked().parcelId()).toList());
    }
    @Test void incompleteForeignOrReorderedBookedProjectionCannotStandForWholeSeal(){
        var bindings=fixture(2);var all=bindings.stream().map(LinehaulRerouteSourcesTests::booked).toList();
        for(List<StationParcelRoutingReads.BookedRouting> rows:List.of(List.<StationParcelRoutingReads.BookedRouting>of(),List.of(all.getFirst()),all,
            List.of(booked(new StationParcelReads.Binding(id(999),id(998))),all.getLast()))){
            when(routing.bookedForTrip(any(),anyList())).thenReturn(rows);
            denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().resolve(view));
        }verifyNoInteractions(restrictions);
    }
    @Test @SuppressWarnings("unchecked") void unavailableForeignAndBlockingRestrictionDeniesCompletePreparation(){
        fixture(2);
        for(DeliveryRestrictionReads.Result result:List.of(new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE),
            new DeliveryRestrictionReads.Unavailable(DeliveryRestrictionReads.UnavailableReason.POLICY_UNAVAILABLE),
            new DeliveryRestrictionReads.Available(snapshot(new StationParcelReads.Binding(id(99),id(98)),false)))){
            doAnswer(x->{var v=mock(DeliveryRestrictionReads.View.class);when(v.result()).thenReturn(result);return ((Function<DeliveryRestrictionReads.View,Object>)x.getArgument(2)).apply(v);}).when(restrictions).readForTrip(any(),any(),any());
            denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().resolve(view));
        }
        doAnswer(x->{StationParcelReads.Binding b=x.getArgument(1);var v=mock(DeliveryRestrictionReads.View.class);when(v.result()).thenReturn(new DeliveryRestrictionReads.Available(snapshot(b,true)));return ((Function<DeliveryRestrictionReads.View,Object>)x.getArgument(2)).apply(v);}).when(restrictions).readForTrip(any(),any(),any());
        denied(LinehaulReroutes.Code.STATE_CONFLICT,()->workflow().resolve(view));
    }

    private static final UUID ORIGIN=id(10001),RECEIVER=id(10002),HUB=id(10003),OTHER=id(10004);
    private static StationNetworkRoutes.Route leg(UUID from,long fv,UUID to,long tv,int link){
        return new StationNetworkRoutes.Route(from,fv,to,"SITE-"+link,tv,id(link),1,"DATASET-1","ROAD_STANDARD","AREA-A","AREA-B",Instant.parse("2020-01-01T00:00:00Z"),null);
    }
    private static StationNetworkRoutes.LinkReference ref(StationNetworkRoutes.Route r){return new StationNetworkRoutes.LinkReference(r.linkId(),r.linkVersion(),r.originSiteId(),r.originSiteVersion(),r.destinationSiteId(),r.destinationSiteVersion());}
    private static List<StationNetworkRoutes.Route> alternate(){return List.of(leg(ORIGIN,1,HUB,2,11001),leg(HUB,2,RECEIVER,3,11002));}
    private List<LinehaulRerouteSources.Selection> planFixture(int size){
        fixture(size);var c=view.context();var trip=mock(LinehaulPlanning.Trip.class);var effective=mock(LinehaulEffectiveRoute.class);
        var originalLeg=leg(ORIGIN,1,RECEIVER,3,11000);when(trip.route()).thenReturn(originalLeg);when(c.trip()).thenReturn(trip);
        when(c.policy()).thenReturn(new LinehaulReroutes.Policy(1,"NETWORK_REROUTE_LOCAL_V1",4,200,Instant.parse("2099-01-01T00:00:00Z")));
        when(c.visitedSiteIds()).thenReturn(List.of(ORIGIN));when(c.originalFinals()).thenReturn(List.of());
        when(c.effectiveRoute()).thenReturn(effective);when(effective.routeKind()).thenReturn(LinehaulEffectiveRoute.RouteKind.ORIGINAL);when(effective.effectiveLeg()).thenReturn(originalLeg);
        doReturn(new StationNetworkRoutes.ReroutePath(RECEIVER,3,List.of())).when(network).originalContinuation(any(),any(),any(),any(),anySet(),anyInt());
        doReturn(new StationNetworkRoutes.ReroutePath(RECEIVER,3,alternate())).when(network).alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt());
        return c.cargo().stream().map(x->new LinehaulRerouteSources.Selection(x.shipmentId(),alternate().stream().map(LinehaulRerouteSourcesTests::ref).toList())).toList();
    }
    private LinehaulRerouteSources.Selection grouped(){
        var selections=planFixture(2);var cargo=view.context().cargo();var first=cargo.getFirst();var second=cargo.getLast();
        when(view.context().cargo()).thenReturn(List.of(first,new LinehaulReroutes.Cargo(second.parcelId(),first.shipmentId(),1,LinehaulReroutes.HolderKind.SITE,"ST-01",null,null)));
        return selections.getFirst();
    }
    @Test void wholeLoadNetworkPlanChecksEveryParcelAndFreezesOriginalFinal(){
        var selections=planFixture(200);var result=workflow().prepare(view,selections);
        assertEquals(200,result.source().parcels().size());assertEquals(200,result.shipments().size());assertEquals(alternate().getFirst(),result.effectiveLeg());
        assertEquals(200,result.shipments().stream().flatMap(x->x.parcelIds().stream()).distinct().count());
        for(var shipment:result.shipments()){
            assertEquals(RECEIVER,shipment.originalFinal().finalSiteId());assertEquals(3,shipment.originalFinal().finalSiteVersion());
            assertTrue(shipment.originalFinal().originalContinuation().isEmpty());assertEquals(alternate(),shipment.alternate().hops());
        }
        verify(network,times(200)).originalContinuation(any(),any(),eq(ORIGIN),eq(RECEIVER),eq(Set.of(ORIGIN)),eq(4));
        verify(network,times(200)).alternateContinuation(any(),any(),eq(ORIGIN),eq(RECEIVER),anyList(),eq(Set.of(ORIGIN)),eq(4));
        assertThrows(UnsupportedOperationException.class,()->result.shipments().clear());
        assertThrows(UnsupportedOperationException.class,()->result.shipments().getFirst().parcelIds().clear());
        verify(view,atLeastOnce()).requireSite(HUB);verify(view,atLeastOnce()).requireSite(RECEIVER);
    }
    @Test void networkSelectionMustMatchEveryShipmentExactlyOnce(){
        var selections=planFixture(2);
        for(var bad:List.of(List.<LinehaulRerouteSources.Selection>of(),List.of(selections.getFirst()),List.of(selections.getFirst(),selections.getFirst()),
            List.of(selections.getFirst(),new LinehaulRerouteSources.Selection(id(15000),selections.getLast().links())),
            List.of(selections.getFirst(),new LinehaulRerouteSources.Selection(selections.getLast().shipmentId(),List.of())),
            List.of(selections.getFirst(),new LinehaulRerouteSources.Selection(selections.getLast().shipmentId(),Collections.nCopies(6,selections.getLast().links().getFirst())))))
            denied(LinehaulReroutes.Code.VALIDATION_FAILED,()->workflow().prepare(view,bad));
        verifyNoInteractions(network);
    }
    @Test void inconsistentBookedFactsWithinOneShipmentDenyBeforeAnyNetworkRead(){
        var selection=grouped();
        when(routing.bookedForTrip(any(),anyList())).thenAnswer(x->{List<StationParcelReads.Binding> batch=x.getArgument(1);var a=booked(batch.getFirst());var b=booked(batch.getLast());
            return List.of(a,new StationParcelRoutingReads.BookedRouting(b.parcelId(),b.shipmentId(),"OTHER_SERVICE",b.datasetVersion(),b.originCode(),b.destinationCode(),b.classification(),b.dropOffCode()));});
        denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().prepare(view,List.of(selection)));verifyNoInteractions(network);
    }
    @Test void missingSecondParcelNetworkOrChangedOriginalFinalCannotProducePartialPlan(){
        var selection=grouped();var counter=new AtomicInteger();
        when(network.originalContinuation(any(),any(),any(),any(),anySet(),anyInt())).thenAnswer(x->{
            if(counter.incrementAndGet()==2)throw new StationNetworkRoutes.Failure(StationNetworkRoutes.Code.ROUTE_UNAVAILABLE);
            return new StationNetworkRoutes.ReroutePath(RECEIVER,3,List.of());});
        denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().prepare(view,List.of(selection)));
        counter.set(0);doAnswer(x->new StationNetworkRoutes.ReroutePath(RECEIVER,counter.incrementAndGet()==1?3:4,List.of())).when(network).originalContinuation(any(),any(),any(),any(),anySet(),anyInt());
        denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().prepare(view,List.of(selection)));
    }
    @Test void laterRerouteKeepsOriginalFinalAndHistoricalWitnessWithoutRecapturing(){
        var selections=planFixture(1);var c=view.context();var original=new LinehaulReroutes.OriginalFinal(selections.getFirst().shipmentId(),RECEIVER,2,List.of());
        when(c.originalFinals()).thenReturn(List.of(original));when(c.effectiveRoute().routeKind()).thenReturn(LinehaulEffectiveRoute.RouteKind.REROUTED);
        when(c.effectiveRoute().effectiveLeg()).thenReturn(leg(ORIGIN,1,OTHER,7,11003));
        var result=workflow().prepare(view,selections);assertSame(original,result.shipments().getFirst().originalFinal());
        assertEquals(2,result.shipments().getFirst().originalFinal().finalSiteVersion());assertEquals(3,result.shipments().getFirst().alternate().finalSiteVersion());
        verify(network,never()).originalContinuation(any(),any(),any(),any(),anySet(),anyInt());
        when(c.originalFinals()).thenReturn(List.of());denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().prepare(view,selections));
    }
    @Test void returnedNetworkMustMatchSelectedLinksContinuityAndFrozenFinal(){
        var selections=planFixture(1);
        var valid=alternate();var stale=List.of(leg(ORIGIN,1,HUB,2,11999),valid.getLast());
        var disconnected=List.of(valid.getFirst(),leg(OTHER,2,RECEIVER,3,11002));
        for(var result:List.of(new StationNetworkRoutes.ReroutePath(OTHER,3,valid),new StationNetworkRoutes.ReroutePath(RECEIVER,4,valid),
            new StationNetworkRoutes.ReroutePath(RECEIVER,3,List.of()),new StationNetworkRoutes.ReroutePath(RECEIVER,3,stale),new StationNetworkRoutes.ReroutePath(RECEIVER,3,disconnected))){
            when(network.alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt())).thenReturn(result);
            denied(LinehaulReroutes.Code.TRANSFER_UNAVAILABLE,()->workflow().prepare(view,selections));
        }
        when(network.alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt())).thenThrow(new StationNetworkRoutes.Failure(StationNetworkRoutes.Code.ROUTE_STALE));
        denied(LinehaulReroutes.Code.ROUTE_STALE,()->workflow().prepare(view,selections));
    }
    @Test void allShipmentsMustUseOneNewEffectiveDirectLeg(){
        var selections=new ArrayList<>(planFixture(2));var another=List.of(leg(ORIGIN,1,OTHER,4,11004),leg(OTHER,4,RECEIVER,3,11005));
        selections.set(1,new LinehaulRerouteSources.Selection(selections.get(1).shipmentId(),another.stream().map(LinehaulRerouteSourcesTests::ref).toList()));
        UUID second=selections.get(1).shipmentId();when(network.alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt())).thenAnswer(x->{StationNetworkRoutes.RerouteParcel parcel=x.getArgument(1);return new StationNetworkRoutes.ReroutePath(RECEIVER,3,second.equals(parcel.shipmentId())?another:alternate());});
        denied(LinehaulReroutes.Code.VALIDATION_FAILED,()->workflow().prepare(view,selections));
        var single=planFixture(1);var direct=List.of(leg(ORIGIN,1,RECEIVER,3,11000));var noop=List.of(new LinehaulRerouteSources.Selection(single.getFirst().shipmentId(),direct.stream().map(LinehaulRerouteSourcesTests::ref).toList()));
        when(network.alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt())).thenReturn(new StationNetworkRoutes.ReroutePath(RECEIVER,3,direct));
        denied(LinehaulReroutes.Code.VALIDATION_FAILED,()->workflow().prepare(view,noop));
    }
    @Test void networkAccessDelegatesOriginalProofAndLateTripChangeDeniesPreparation(){
        var selections=planFixture(1);var resource=new Object();var original=view.context();
        when(network.alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt())).thenAnswer(x->{
            StationNetworkRoutes.RerouteAccess access=x.getArgument(0);StationNetworkRoutes.RerouteParcel parcel=x.getArgument(1);
            access.requireCurrent(resource);access.requireParcel(parcel.parcelId(),parcel.shipmentId());access.requireSite(HUB);
            return new StationNetworkRoutes.ReroutePath(RECEIVER,3,alternate());});
        workflow().prepare(view,selections);verify(view).requireCurrent(resource);verify(view,atLeastOnce()).requireSite(HUB);
        var changed=mock(LinehaulReroutes.Context.class);
        doAnswer(x->{when(view.context()).thenReturn(changed);return new StationNetworkRoutes.ReroutePath(RECEIVER,3,alternate());}).when(network).alternateContinuation(any(),any(),any(),any(),anyList(),anySet(),anyInt());
        denied(LinehaulReroutes.Code.PRECONDITION_STALE,()->workflow().prepare(view,selections));when(view.context()).thenReturn(original);
    }
}
