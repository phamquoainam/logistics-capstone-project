package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.util.*;
import java.time.Instant;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

final class LinehaulPlanningWorkflowTests {
    @Test void missingCourierLabelWiringCannotInvokeOperationsOnlyOrdersPort(){
        var ops=mock(OperationalStaffAdmission.class);var courier=mock(CourierAdmission.class);var inventory=mock(StationInventory.class);
        var trips=mock(LinehaulPlanning.class);var parcels=mock(StationParcelReads.class);var coverage=mock(OperationsCoverageReads.class);
        var flow=new LinehaulPlanningWorkflow(ops,courier,inventory,trips,parcels,coverage);
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->flow.courierDetail(mock(CourierAdmission.Context.class),UUID.randomUUID())).code());
        verifyNoInteractions(ops,courier,inventory,trips,parcels,coverage);
    }

    private LinehaulPlanning.RoutedTrip routed(int count){
        var stamp=Instant.now();UUID origin=UUID.randomUUID(),destination=UUID.randomUUID(),trip=UUID.randomUUID(),manifest=UUID.randomUUID(),seal=UUID.randomUUID(),assignment=UUID.randomUUID();
        var route=new StationNetworkRoutes.Route(origin,1,destination,"DEST",1,UUID.randomUUID(),1,"NETWORK-1","ROAD_STANDARD","A1","A2",stamp.minusSeconds(60),null);
        var cargo=new ArrayList<LinehaulPlanning.Item>();UUID shipment=UUID.randomUUID();
        for(int n=0;n<count;n++)cargo.add(new LinehaulPlanning.Item(UUID.randomUUID(),shipment,null));
        var value=new LinehaulPlanning.Trip(trip,"TRIP",2,"ASSIGNED",manifest,3,new LinehaulPlanning.Seal(seal,3,stamp),route,
            new LinehaulPlanning.Assignment(assignment,1,UUID.randomUUID(),"Synthetic Driver"),cargo,stamp,stamp,"LOCAL_TEST");
        var effective=new LinehaulEffectiveRoute("LINEHAUL_EFFECTIVE_ROUTE_2",trip,2,assignment,1,manifest,3,seal,LinehaulEffectiveRoute.RouteKind.ORIGINAL,0,null,destination,route,LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED,List.of());
        return new LinehaulPlanning.RoutedTrip("LINEHAUL_TRIP_ROUTING_2",value,effective);
    }
    private void issue(LinehaulPlanning trips,LinehaulPlanning.RoutedTrip snapshot,LinehaulPlanning.RoutedTripView view){
        when(view.routedTrip()).thenReturn(snapshot);
        doAnswer(invocation->{Function<LinehaulPlanning.RoutedTripView,Object> work=invocation.getArgument(2);return work.apply(view);})
            .when(trips).courierRoutedDetail(any(),eq(snapshot.trip().id()),any());
    }
    @Test void routedCourierDetailUsesWholeExpectedSetInBoundedOrdersBatches(){
        var courier=mock(CourierAdmission.class);var trips=mock(LinehaulPlanning.class);var parcels=mock(StationParcelReads.class);
        var context=mock(CourierAdmission.Context.class);var snapshot=routed(101);var view=mock(LinehaulPlanning.RoutedTripView.class);issue(trips,snapshot,view);
        Object resource=new Object();var sizes=new ArrayList<Integer>();
        when(parcels.expectedTransferLabels(any(),any())).thenAnswer(invocation->{
            StationParcelReads.ExpectedTransferAccess access=invocation.getArgument(0);List<StationParcelReads.Binding> refs=invocation.getArgument(1);sizes.add(refs.size());
            access.requireCurrent(resource);for(var ref:refs)access.requireExpectedBinding(ref);
            return refs.stream().map(ref->new StationParcelReads.Label(ref.parcelId(),ref.shipmentId(),"AP-P-"+ref.parcelId().toString().replace("-",""))).toList();
        });
        var flow=new LinehaulPlanningWorkflow(mock(OperationalStaffAdmission.class),courier,mock(StationInventory.class),trips,parcels,mock(OperationsCoverageReads.class),true);
        var actual=flow.courierRoutedDetail(context,snapshot.trip().id());assertEquals(List.of(100,1),sizes);assertEquals(101,actual.trip().items().size());
        assertSame(snapshot.effectiveRoute(),actual.effectiveRoute());assertEquals(snapshot.trip().route(),actual.trip().route());assertEquals(snapshot.trip().assignment(),actual.trip().assignment());assertEquals(snapshot.trip().seal(),actual.trip().seal());
        for(int n=0;n<101;n++){var expected=snapshot.trip().items().get(n);var item=actual.trip().items().get(n);assertEquals(expected.parcelId(),item.parcelId());assertEquals(expected.shipmentId(),item.shipmentId());assertEquals("AP-P-"+expected.parcelId().toString().replace("-",""),item.barcode());verify(view).requireExpected(expected.parcelId(),expected.shipmentId());}
        verify(courier,times(2)).requireCurrent(context,resource);verify(view,times(2)).requireCurrent(resource);verify(parcels,never()).get(any(),any());
    }
    @Test void routedCourierDisabledTruncatedAndForeignLabelsStayUnavailable(){
        var courier=mock(CourierAdmission.class);var trips=mock(LinehaulPlanning.class);var parcels=mock(StationParcelReads.class);var context=mock(CourierAdmission.Context.class);
        var disabled=new LinehaulPlanningWorkflow(mock(OperationalStaffAdmission.class),courier,mock(StationInventory.class),trips,parcels,mock(OperationsCoverageReads.class),false);
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->disabled.courierRoutedDetail(context,UUID.randomUUID())).code());verifyNoInteractions(courier,trips,parcels);
        var snapshot=routed(2);var view=mock(LinehaulPlanning.RoutedTripView.class);issue(trips,snapshot,view);
        var flow=new LinehaulPlanningWorkflow(mock(OperationalStaffAdmission.class),courier,mock(StationInventory.class),trips,parcels,mock(OperationsCoverageReads.class),true);
        when(parcels.expectedTransferLabels(any(),any())).thenReturn(List.of());
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->flow.courierRoutedDetail(context,snapshot.trip().id())).code());
        var a=snapshot.trip().items().getFirst();var b=snapshot.trip().items().getLast();
        when(parcels.expectedTransferLabels(any(),any())).thenReturn(List.of(new StationParcelReads.Label(a.parcelId(),a.shipmentId(),"FORGED"),new StationParcelReads.Label(b.parcelId(),b.shipmentId(),"AP-P-"+b.parcelId().toString().replace("-",""))));
        assertEquals(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE,assertThrows(LinehaulPlanning.Failure.class,()->flow.courierRoutedDetail(context,snapshot.trip().id())).code());verify(parcels,never()).get(any(),any());
    }
}
