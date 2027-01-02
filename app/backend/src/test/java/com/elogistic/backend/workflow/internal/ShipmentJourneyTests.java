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

    @Test void loadsDistinguishReleasedHeldCompletedAndRevokedWithoutCountingSuccessorTwice() {
        UUID first=UUID.randomUUID(),second=UUID.randomUUID(),job=UUID.randomUUID();
        var rows=List.of(new ShipmentMovementReads.Delivery(job,first,a,shipment,time,false,true),
                new ShipmentMovementReads.Delivery(job,first,b,shipment,time,false,false),
                new ShipmentMovementReads.Delivery(UUID.randomUUID(),first,a,shipment,time.minusSeconds(1),false,true),
                new ShipmentMovementReads.Delivery(UUID.randomUUID(),second,a,shipment,time,true,false));
        var events=List.of(new ShipmentJourney.Fact(a,"STATION_DELIVERY_RELEASE",time,site,"A",null,first),
                new ShipmentJourney.Fact(b,"STATION_DELIVERY_RELEASE",time,site,"A",null,first),
                new ShipmentJourney.Fact(a,"DELIVERY_FAILED",time.plusSeconds(2),null,null,null,null),
                new ShipmentJourney.Fact(b,"DELIVERED",time.plusSeconds(2),null,null,null,null));
        var loads=OperationsShipmentRegister.loads(rows,Map.of(shipment,events),site);
        assertEquals(2,loads.size());
        var courier=loads.getFirst();
        assertEquals(2,courier.assigned());
        assertEquals(1,courier.held());
        assertEquals(1,courier.failed());
        assertEquals(1,courier.completed());
        assertEquals(0,courier.remaining());
        assertEquals("PARTIAL",courier.tasks().getFirst().status());
        assertEquals("REVOKED",loads.getLast().tasks().getFirst().status());
        assertEquals(0,loads.getLast().held());
        assertNull(register.couriers(context,basic));
        verifyNoInteractions(dispatch);
    }

    @Test void failureHintsRespectCodAssignmentExpiryAndRights() {
        var rights=Set.of("DELIVERY_ASSIGNMENT_WRITE","STATION_HANDBACK_READ");
        var job=UUID.randomUUID();
        var driver=UUID.randomUUID();
        for (var reason:List.of("RECIPIENT_ABSENT","RECIPIENT_RESCHEDULED","REFUSED","COD_PAYMENT_REFUSED","COD_PAYMENT_UNAVAILABLE")) {
            var cod=new Attempt(a,job,driver,1,reason,time,null,null,false);
            assertEquals(reason.equals("REFUSED")?"HANDBACK":"VERIFY",
                    OperationsShipmentRegister.failureAction(cod,rights,time));
            assertEquals("HANDBACK",OperationsShipmentRegister.failureAction(cod,rights,time.plusSeconds(86400)));
            assertEquals("VERIFY",OperationsShipmentRegister.failureAction(cod,Set.of(),time.plusSeconds(86400)));
        }
        var plain=new Attempt(a,job,driver,1,"RECIPIENT_ABSENT",time,null,null,true);
        assertEquals("REATTEMPT",OperationsShipmentRegister.failureAction(plain,rights,time.plusSeconds(86399)));
        assertEquals("VERIFY",OperationsShipmentRegister.failureAction(plain,Set.of(),time));
    }

    @Test void mixedParcelQueuesMatchListAndRespectLocalRights(){
        var access=new SiteAccess(basic.site(),List.of("SITE_READ","STATION_INVENTORY_READ","RECEIVING_READ",
                "DELIVERY_ASSIGNMENT_READ","DELIVERY_ELIGIBILITY_READ"),basic.permissionsUntil());
        when(orders.history(any(),eq(ids))).thenReturn(new History(List.of(new Event(shipment,a,"DELIVERY_FAILED",time.plusSeconds(2)),
                new Event(shipment,b,"DELIVERY_FAILED",time.plusSeconds(2))),List.of(a)));
        when(dispatch.movements(any(),eq(ids))).thenReturn(List.of(move(a,"STATION_DELIVERY_RELEASE",1),
                move(b,"STATION_DELIVERY_RELEASE",1),move(b,"REATTEMPT",3)));
        var counts=register.exceptionCounts(context,access);
        for (var key:List.of("hold","failed","reattempt","partial")) assertEquals(1L,counts.get(key));
        assertEquals(0L,counts.get("delivered"));
        for(var filter:List.of("HOLD","DELIVERY_FAILED","REATTEMPT")){
            var page=register.page(context,access,null,null,filter,null,1);
            assertEquals(1,page.total());
            assertEquals("PARTIAL",page.items().getFirst().status());
        }
        var restricted=register.exceptionCounts(context,basic);
        assertEquals(1L,restricted.get("partial"));
        for (var key:List.of("hold","failed","reattempt")) assertFalse(restricted.containsKey(key));
        var detail=register.detail(context,basic,shipment).orElseThrow();
        assertEquals("DELIVERY_FAILED",detail.parcels().getFirst().status());
        assertEquals("REATTEMPT",detail.parcels().getLast().status());
        assertEquals(List.of("BOOKED","OUT_FOR_DELIVERY","DELIVERY_FAILED","REATTEMPT"),
                detail.parcels().getLast().timeline().stream().map(OperationsShipmentRegister.Step::status).toList());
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
