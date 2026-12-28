package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.orders.api.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.workflow.internal.DestinationPhysicalChecks.*;

/** Owning port fixtures only; native two-leg composition is verified separately. */
class DestinationPhysicalChecksTests {
    private final UUID site=UUID.randomUUID(),parcel=UUID.randomUUID(),shipment=UUID.randomUUID();
    private final StationParcelReads.Binding binding=new StationParcelReads.Binding(parcel,shipment);
    private final Object resource=new Object();
    private final Instant time=Instant.parse("2026-12-05T00:00:00Z");
    private boolean current=true,held=true;
    private DestinationDeliveryFacts.Page page=page("STATION","FINAL",true,List.of());
    private StationParcelReads.Access escaped;
    private final DestinationDeliveryFacts.View view=new DestinationDeliveryFacts.View(){
        public void requireCurrent(Object actual){if(actual!=resource||!current)throw new IllegalStateException("NATIVE_AUTHORITY_LOST");}
        public void requireHeld(UUID p,UUID s){requireCurrent(resource);if(!held||!parcel.equals(p)||!shipment.equals(s))throw new IllegalStateException("NATIVE_HELD_BINDING_LOST");}
        public DestinationDeliveryFacts.Page page(){requireCurrent(resource);return page;}
    };
    private StationParcelRoutingReads.Routing original(){return new StationParcelRoutingReads.Routing(parcel,shipment,"ROAD","DATASET","CUSTOMER-ORIGIN","FINAL","INTER","DROP-OFF",2);}
    private DestinationDeliveryFacts.Page page(String type,String area,boolean received,List<DestinationDeliveryFacts.Discrepancy> cases){
        UUID movement=received?UUID.randomUUID():null;
        var route=new StationNetworkRoutes.Route(UUID.randomUUID(),1,site,"SITE",1,UUID.randomUUID(),1,"DATASET","ROAD","HUB-AREA",area,time,null);
        var receipt=received?new DestinationDeliveryFacts.Receiving(UUID.randomUUID(),movement,UUID.randomUUID(),5,UUID.randomUUID(),time,route):null;
        var item=new DestinationDeliveryFacts.Held(parcel,shipment,received?5:1,movement,receipt,received?2:0,"a".repeat(64),cases);
        return new DestinationDeliveryFacts.Page(DestinationDeliveryFacts.SCHEMA,new DestinationDeliveryFacts.Site(site,"SITE",type,area,1),List.of(item),1,null);
    }
    private StationParcelRoutingReads source(StationParcelRoutingReads.Routing result){
        return (access,b)->{assertEquals(binding,b);access.requireCurrent(resource);access.requireHeld(b);escaped=access;return result;};
    }
    private Result read(){return new DestinationPhysicalChecks(source(original())).read(view,binding,r->r);}
    private static Verified verified(Result result){return assertInstanceOf(Verified.class,result);}
    @Test void receivedFinalStationMatchesOriginalBookedServiceAcrossHubOrigin(){
        var result=verified(read());assertEquals(original(),result.original());assertTrue(result.blockers().isEmpty());
        assertNotEquals(original().originCode(),page.items().getFirst().receiving().route().originAreaCode());
        assertThrows(UnsupportedOperationException.class,()->result.blockers().add(Blocker.NOT_RECEIVED));
    }
    @Test void receivedHubInFinalAreaRemainsIntermediate(){
        page=page("HUB","FINAL",true,List.of());assertEquals(List.of(Blocker.INTERMEDIATE_SITE),verified(read()).blockers());
    }
    @Test void pickupReceivingCannotAuthorizeAnAssignmentEvenAtFinalStation(){
        for(long version:List.of(4L,6L)) {
            var row=new DestinationDeliveryFacts.Held(parcel,shipment,version,UUID.randomUUID(),null,
                    (version-2)/2,"a".repeat(64),List.of());
            page=new DestinationDeliveryFacts.Page(page.schemaVersion(),page.site(),List.of(row),1,null);
            assertEquals(List.of(Blocker.RESTRICTION_OUTSIDE_POLICY_SCOPE),verified(read()).blockers());
        }
    }
    @Test void intakeWithoutReceivingCannotProveFinalDestination(){
        page=page("STATION","FINAL",false,List.of());assertEquals(List.of(Blocker.NOT_RECEIVED),verified(read()).blockers());
        for(long version:List.of(2L,5L,7L)) {
            var row=new DestinationDeliveryFacts.Held(parcel,shipment,version,UUID.randomUUID(),null,
                    version==2?0:(version-3)/2,"a".repeat(64),List.of());
            page=new DestinationDeliveryFacts.Page(page.schemaVersion(),page.site(),List.of(row),1,null);
            assertEquals(List.of(Blocker.NOT_RECEIVED),verified(read()).blockers());
        }
    }
    @Test void wrongAreaAndRouteKeepEveryBlocker(){
        page=page("HUB","OTHER",true,List.of());
        assertEquals(List.of(Blocker.INTERMEDIATE_SITE,Blocker.WRONG_DESTINATION,Blocker.ROUTE_MISMATCH),verified(read()).blockers());
        var wrong=new StationParcelRoutingReads.Routing(parcel,shipment,"OTHER_SERVICE","OTHER_DATASET","CUSTOMER-ORIGIN","OTHER","INTER","DROP-OFF",2);
        page=page("STATION","FINAL",true,List.of());
        assertEquals(List.of(Blocker.WRONG_DESTINATION,Blocker.ROUTE_MISMATCH),verified(new DestinationPhysicalChecks(source(wrong)).read(view,binding,r->r)).blockers());
    }
    @Test void persistedAffectedOpenCasesRemainBlocking(){
        var discrepancy=new DestinationDeliveryFacts.Discrepancy(UUID.randomUUID(),LinehaulReceiving.DiscrepancyKind.MISSING,time);
        page=page("STATION","FINAL",true,List.of(discrepancy));assertEquals(List.of(Blocker.OPEN_DISCREPANCY),verified(read()).blockers());
    }
    @Test void missingOrMalformedOriginalSourceRemainsUnavailable(){
        assertEquals(new Unavailable(Reason.BOOKED_ROUTE_UNAVAILABLE),new DestinationPhysicalChecks(null).read(view,binding,r->r));
        assertEquals(new Unavailable(Reason.BOOKED_ROUTE_UNAVAILABLE),new DestinationPhysicalChecks(source(null)).read(view,binding,r->r));
        var bad=new StationParcelRoutingReads.Routing(parcel,shipment,null,"DATASET","ORIGIN","FINAL","INTER","DROP-OFF",2);
        assertEquals(new Unavailable(Reason.BOOKED_ROUTE_INCOMPLETE),new DestinationPhysicalChecks(source(bad)).read(view,binding,r->r));
        StationParcelRoutingReads absent=(access,b)->{access.requireCurrent(resource);throw new IllegalStateException("STATION_PARCEL_ROUTING_UNAVAILABLE");};
        assertEquals(new Unavailable(Reason.BOOKED_ROUTE_UNAVAILABLE),new DestinationPhysicalChecks(absent).read(view,binding,r->r));
    }
    @Test void foreignOriginalBindingDeniesBeforeProjection(){
        var foreign=new StationParcelRoutingReads.Routing(UUID.randomUUID(),shipment,"ROAD","DATASET","ORIGIN","FINAL","INTER","DROP-OFF",2);
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(source(foreign)).read(view,binding,r->{fail("Foreign result must not reach projection");return r;}));
        StationParcelRoutingReads foreignAccess=(access,b)->{access.requireHeld(new StationParcelReads.Binding(parcel,UUID.randomUUID()));return original();};
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(foreignAccess).read(view,binding,r->r));
    }
    @Test void unboundForeignOrOtherThreadResourceCannotDiscloseFacts()throws Exception{
        for(boolean bind:List.of(false,true)){
            StationParcelRoutingReads invalid=(access,b)->{if(bind)access.requireCurrent(new Object());return original();};
            assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(invalid).read(view,binding,r->{fail("Invalid resource must not reach projection");return r;}));
        }
        try(var worker=Executors.newSingleThreadExecutor()){
            StationParcelRoutingReads differentThread=(access,b)->{
                var result=worker.submit(()->assertThrows(IllegalStateException.class,()->access.requireCurrent(resource)));
                try{result.get(2,TimeUnit.SECONDS);}catch(Exception e){throw new AssertionError(e);}
                access.requireCurrent(resource);access.requireHeld(b);return original();
            };
            assertTrue(verified(new DestinationPhysicalChecks(differentThread).read(view,binding,r->r)).blockers().isEmpty());
        }
    }
    @Test void owningViewLosesAuthorityOrHeldBindingBeforeReturn(){
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(source(original())).read(view,binding,r->{current=false;return r;}));
        current=true;
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(null).read(view,binding,r->{held=false;return r;}));
    }
    @Test void copiedPhysicalMetadataCannotReplaceTheIssuedView(){
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(source(original())).read(view,new StationParcelReads.Binding(parcel,UUID.randomUUID()),r->r));
        assertThrows(IllegalStateException.class,()->new DestinationPhysicalChecks(source(original())).read(view,binding,r->{page=page("STATION","CHANGED",true,List.of());return r;}));
    }
    @Test void inconsistentReceiptPathOrCustodyRemainsUnavailable(){
        var before=page;var first=before.items().getFirst();
        for(var invalid:List.of(
            new DestinationDeliveryFacts.Held(parcel,shipment,4,first.currentMovementId(),first.receiving(),2,"a".repeat(64),List.of()),
            new DestinationDeliveryFacts.Held(parcel,shipment,5,UUID.randomUUID(),first.receiving(),2,"a".repeat(64),List.of()),
            new DestinationDeliveryFacts.Held(parcel,shipment,5,first.currentMovementId(),first.receiving(),1,"a".repeat(64),List.of()),
            new DestinationDeliveryFacts.Held(parcel,shipment,5,first.currentMovementId(),first.receiving(),2,"invalid",List.of()))){
            page=new DestinationDeliveryFacts.Page(before.schemaVersion(),before.site(),List.of(invalid),1,null);
            assertEquals(new Unavailable(Reason.PHYSICAL_SOURCE_INCOMPLETE),read());
        }
        page=new DestinationDeliveryFacts.Page(before.schemaVersion(),before.site(),List.of(),0,null);
        assertEquals(new Unavailable(Reason.PHYSICAL_SOURCE_INCOMPLETE),read());
    }
    @Test void originalRoutingAccessExpiresAfterProjection(){
        assertTrue(verified(read()).blockers().isEmpty());assertNotNull(escaped);
        assertThrows(IllegalStateException.class,()->escaped.requireCurrent(resource));
        assertThrows(IllegalStateException.class,()->escaped.requireHeld(binding));
    }
}
