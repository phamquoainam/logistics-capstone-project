package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryAssignmentLoadReadsTests {
    private final DeliveryAssignments assignments=mock(DeliveryAssignments.class);
    private final StationParcelReads labels=mock(StationParcelReads.class);
    private final DeliveryAssignments.View view=mock(DeliveryAssignments.View.class);
    private final DeliveryAssignments.OpsAccess ops=mock(DeliveryAssignments.OpsAccess.class);
    private final DeliveryAssignments.CourierAccess courier=mock(DeliveryAssignments.CourierAccess.class);
    private final UUID site=UUID.randomUUID(),id=UUID.randomUUID(),courierId=UUID.randomUUID();
    private DeliveryAssignments.Assignment assignment(int count){
        var items=new ArrayList<DeliveryAssignments.Item>();
        for(int i=0;i<count;i++)items.add(new DeliveryAssignments.Item(new StationParcelReads.Binding(UUID.randomUUID(),UUID.randomUUID()),5));
        return new DeliveryAssignments.Assignment(id,site,courierId,1,DeliveryAssignments.State.ASSIGNED,items,Instant.EPOCH,Instant.EPOCH);
    }
    @SuppressWarnings("unchecked") private void issue(DeliveryAssignments.Assignment full){
        when(view.assignment()).thenReturn(full);
        when(assignments.detail(same(ops),eq(site),eq(id),any())).thenAnswer(call->call.<Function<DeliveryAssignments.View,Object>>getArgument(3).apply(view));
        when(assignments.courierDetail(same(courier),eq(id),any())).thenAnswer(call->call.<Function<DeliveryAssignments.View,Object>>getArgument(2).apply(view));
        when(labels.deliveryAssignmentLabels(any(),anyList())).thenAnswer(call->{
            var access=call.<StationParcelReads.DeliveryAssignmentAccess>getArgument(0);
            var bindings=call.<List<StationParcelReads.Binding>>getArgument(1);
            Object resource=new Object();access.requireCurrent(resource);bindings.forEach(access::requireAssigned);
            return bindings.stream().map(b->new StationParcelReads.Label(b.parcelId(),b.shipmentId(),"AP-P-"+b.parcelId().toString().replace("-",""))).toList();
        });
    }
    @Test void wholeCanonicalLoadIsRenderedAcrossEveryHundredItemBatch(){
        var full=assignment(201);issue(full);
        var result=new DeliveryAssignmentLoadReads(assignments,labels).ops(ops,site,id);
        assertEquals(full,result.assignment());assertEquals(201,result.labels().size());
        assertEquals(full.items().stream().map(i->i.binding().parcelId()).toList(),result.labels().stream().map(StationParcelReads.Label::parcelId).toList());
        verify(labels,times(3)).deliveryAssignmentLabels(any(),anyList());
        full.items().forEach(item->verify(view).requireAssigned(item.binding()));
        assertThrows(UnsupportedOperationException.class,()->result.labels().clear());
    }
    @Test void courierUsesItsOwnIssuedProofAndDoesNotFallBackToOpsOrHeldReads(){
        var full=assignment(1);issue(full);
        assertEquals(full,new DeliveryAssignmentLoadReads(assignments,labels).courier(courier,id).assignment());
        verify(assignments).courierDetail(same(courier),eq(id),any());
        verify(assignments,never()).detail(any(),any(),any(),any());
        verify(labels,never()).labels(any(),anyList());
    }
    @Test void missingForeignReorderedOrMalformedLabelsDenyTheWholeLoad(){
        var full=assignment(2);issue(full);var reads=new DeliveryAssignmentLoadReads(assignments,labels);
        doReturn(List.of()).when(labels).deliveryAssignmentLabels(any(),anyList());
        assertThrows(IllegalStateException.class,()->reads.ops(ops,site,id));
        var foreign=new StationParcelReads.Label(UUID.randomUUID(),UUID.randomUUID(),"AP-P-foreign");
        doReturn(List.of(foreign,foreign)).when(labels).deliveryAssignmentLabels(any(),anyList());
        assertThrows(IllegalStateException.class,()->reads.ops(ops,site,id));
        var correct=full.items().stream().map(i->new StationParcelReads.Label(i.binding().parcelId(),i.binding().shipmentId(),"AP-P-"+i.binding().parcelId().toString().replace("-",""))).toList();
        doReturn(correct.reversed()).when(labels).deliveryAssignmentLabels(any(),anyList());
        assertThrows(IllegalStateException.class,()->reads.ops(ops,site,id));
        var invalid=List.of(new StationParcelReads.Label(correct.getFirst().parcelId(),correct.getFirst().shipmentId(),"invalid"),correct.getLast());
        doReturn(invalid).when(labels).deliveryAssignmentLabels(any(),anyList());
        assertThrows(IllegalStateException.class,()->reads.ops(ops,site,id));
    }
    @Test void staleAssignmentOrRevokedCurrentnessCannotReturnPartialLabels(){
        var full=assignment(101);issue(full);var reads=new DeliveryAssignmentLoadReads(assignments,labels);
        doThrow(new SecurityException("REVOKED_NATIVE_PROOF")).when(view).requireCurrent(any());
        assertThrows(SecurityException.class,()->reads.ops(ops,site,id));
        reset(view);when(view.assignment()).thenReturn(full,assignment(1));
        assertThrows(IllegalStateException.class,()->reads.ops(ops,site,id));
    }
}
