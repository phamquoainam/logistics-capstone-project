package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.OperationalStationIntake.OperationalSite;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.dispatch.api.ShipmentMovementReads.Movement;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShipmentJourneyTests {
    private final UUID site=UUID.randomUUID(),shipment=UUID.randomUUID(),a=UUID.randomUUID(),b=UUID.randomUUID();
    private final Instant time=Instant.parse("2026-12-01T06:00:00Z");
    private final List<UUID> ids=List.of(shipment), parcels=List.of(a,b);
    private final OperationalStaffAdmission ops=mock(OperationalStaffAdmission.class);
    private final OperationalStaffAdmission.Context context=new OperationalStaffAdmission.Context(
            UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Ops",1));
    private final ShipmentJourneyReads orders=mock(ShipmentJourneyReads.class);
    private final ShipmentMovementReads dispatch=mock(ShipmentMovementReads.class);
    private final ShipmentJourney journey=new ShipmentJourney(orders,dispatch);
    private final OperationsShipmentRegister register=new OperationsShipmentRegister(ops,orders,dispatch,journey);
    private final SiteAccess basic=new SiteAccess(new OperationalSite(site,"A","A","STATION","ACTIVE",1,
            List.of("SITE_READ","LINEHAUL_RECEIVING"),time,null),
            List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ"),time.plusSeconds(60));

    ShipmentJourneyTests(){
        when(dispatch.available(any())).thenReturn(true);
        when(dispatch.received(any(),eq(site),eq("A"))).thenReturn(ids);
        when(orders.page(any(),isNull(),isNull(),eq(ids),any(),isNull(),isNull()))
                .thenReturn(List.of(new Shipment(shipment,"AP-SIM-"+shipment.toString().replace("-",""),time,parcels,"B")));
    }

    private Movement move(UUID id,String kind,long second){
        return new Movement(shipment,id,kind,time.plusSeconds(second),site,"A",UUID.randomUUID(),UUID.randomUUID());
    }

    @Test void mixedParcelQueuesMatchListAndRespectLocalRights(){
        var access=new SiteAccess(basic.site(),List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ",
                "DELIVERY_ASSIGNMENT_READ","DELIVERY_ELIGIBILITY_READ"),basic.permissionsUntil());
        when(orders.history(any(),eq(ids))).thenReturn(new History(List.of(new Event(shipment,a,"DELIVERY_FAILED",time.plusSeconds(2)),
                new Event(shipment,b,"DELIVERY_FAILED",time.plusSeconds(2))),List.of(a)));
        when(dispatch.movements(any(),eq(ids))).thenReturn(List.of(move(a,"STATION_DELIVERY_RELEASE",1),
                move(b,"STATION_DELIVERY_RELEASE",1),move(b,"REATTEMPT",3)));
        assertEquals(Map.of("hold",1L,"failed",1L,"reattempt",1L),register.exceptionCounts(context,access));
        for(var filter:List.of("HOLD","DELIVERY_FAILED","REATTEMPT")){
            var page=register.page(context,access,null,null,filter,null,1);
            assertEquals(1,page.total());
            assertEquals("PARTIAL",page.items().getFirst().status());
        }
        assertTrue(register.exceptionCounts(context,basic).isEmpty());
        var detail=register.detail(context,basic,shipment).orElseThrow();
        assertNull(detail.codStatus());
        assertTrue(detail.parcels().stream().allMatch(p->p.courierId()==null && p.exception()==null && p.manifestId()==null));
    }

    @Test void onlyPhysicalReceiptConcludesReturnAndCustomerCannotSeeOperationalFields(){
        when(orders.history(any(),eq(ids))).thenReturn(new History(List.of(
                new Event(shipment,a,"RETURN_APPROVED",time.plusSeconds(3))),List.of()));
        var handback=move(a,"STATION_HANDBACK",2);
        var moving=move(a,"OUTBOUND_HANDOVER",4);
        var received=move(a,"DESTINATION_RECEIVING",5);
        when(dispatch.movements(any(),eq(ids))).thenReturn(List.of(handback))
                .thenReturn(List.of(handback,moving,received))
                .thenReturn(List.of(handback,moving,received,move(a,"RETURN_TO_SENDER",6)));
        assertEquals(List.of(new ShipmentJourney.Milestone(a,"HANDBACK",time.plusSeconds(2))),
                journey.afterSales(tx->{},shipment,parcels));
        assertEquals("RETURNING",journey.afterSales(tx->{},shipment,parcels).getLast().status());
        assertEquals(new ShipmentJourney.Milestone(a,"RETURNED",time.plusSeconds(6)),
                journey.afterSales(tx->{},shipment,parcels).getLast());
    }

    @Test void rechecksCurrentAuthorityAndRejectsMissingOrInconsistentSources(){
        var denied=new SiteAccess(basic.site(),List.of("SITE_READ","RECEIVING_READ"),basic.permissionsUntil());
        assertThrows(SecurityException.class,()->register.detail(context,denied,shipment));
        verifyNoInteractions(dispatch,orders);
        when(orders.history(any(),eq(ids))).thenReturn(new History(List.of(),List.of()));
        doThrow(new SecurityException()).when(ops).requireCurrent(context);
        assertThrows(SecurityException.class,()->register.detail(context,basic,shipment));
        when(dispatch.movements(any(),eq(ids))).thenReturn(List.of(move(UUID.randomUUID(),"RETURN_TO_SENDER",4)));
        assertThrows(IllegalStateException.class,()->journey.afterSales(tx->{},shipment,parcels));
        when(dispatch.available(any())).thenReturn(false);
        assertThrows(CustomerDeliveryTracking.Unavailable.class,()->journey.afterSales(tx->{},shipment,parcels));
    }
}
