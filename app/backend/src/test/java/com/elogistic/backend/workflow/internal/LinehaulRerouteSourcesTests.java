package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.LinehaulReroutes;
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
    private final StationParcelRoutingReads routing=mock(StationParcelRoutingReads.class);
    private final DeliveryRestrictionReads restrictions=mock(DeliveryRestrictionReads.class);
    private final LinehaulReroutes.TripView view=mock(LinehaulReroutes.TripView.class);
    private final List<StationParcelReads.Binding> observed=new ArrayList<>();
    private static UUID id(int n){return UUID.fromString((n%2==0?"80000000":"00000000")+"-0000-4000-8000-"+String.format("%012d",n));}
    private LinehaulRerouteSources workflow(){return new LinehaulRerouteSources(mock(OperationalStaffAdmission.class),mock(LinehaulReroutes.class),routing,restrictions);}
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
}
