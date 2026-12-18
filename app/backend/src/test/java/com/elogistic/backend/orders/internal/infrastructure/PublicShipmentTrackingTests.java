package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.api.PublicShipmentTracking.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Explicit storage/admission fixtures: not genuine cross-portal acceptance. */
class PublicShipmentTrackingTests {
    private final UUID shipment=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID(),event=UUID.randomUUID();
    private final String reference="APT-"+"a".repeat(64);
    private final Instant booked=Instant.parse("2026-12-03T01:00:00Z");
    private JdbcDataSource source;private JdbcTemplate jdbc;private TransactionTemplate read,write;
    private PilotHandling handling;private JdbcPublicShipmentTracking tracking;
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA orders");
        jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID PRIMARY KEY,created_at TIMESTAMP WITH TIME ZONE,public_tracking_reference VARCHAR,private_contact VARCHAR,owner_type VARCHAR)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY,shipment_id UUID)");
        jdbc.execute("CREATE TABLE orders.pilot_tracking_event(id UUID PRIMARY KEY,shipment_id UUID,event_type VARCHAR,occurred_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel_event(event_id UUID,parcel_id UUID,shipment_id UUID)");
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,?,?,'PRIVATE-MUST-NOT-LEAVE','PERSONAL')",shipment,Timestamp.from(booked),reference);
        jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?),(?,?)",p1,shipment,p2,shipment);
        read=new TransactionTemplate(new DataSourceTransactionManager(source));read.setReadOnly(true);
        write=new TransactionTemplate(new DataSourceTransactionManager(source));handling=mock(PilotHandling.class);tracking=new JdbcPublicShipmentTracking(source,handling,true);
    }
    private View lookup(){return read.execute(s->tracking.lookup(reference));}
    private void retainedMode(){jdbc.execute("ALTER TABLE orders.pilot_shipment ADD booking_state VARCHAR DEFAULT 'CONFIRMED'");read.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);}
    @Test void retainedProjectionUsesOpaqueOrdersBindingAndOnlyCoarsePublicFields()throws Exception{
        retainedMode();accepted();var time=booked.plusSeconds(20);
        var result=read.execute(s->tracking.lookup(reference,(resource,id,parcels,at)->{
            assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(shipment,id);assertEquals(Set.of(p1,p2),parcels);assertEquals(booked.plusSeconds(10),at);
            return List.of(new Milestone(MilestoneType.HANDOVER_RECORDED,time));
        }));
        assertEquals("PUBLIC_TRACKING_2",result.schemaVersion());assertEquals(Progress.HANDOVER_RECORDED,result.progress());assertEquals(3,result.milestones().size());
        String json=JsonMapper.builder().build().writeValueAsString(result);
        for(String secret:List.of(shipment.toString(),p1.toString(),p2.toString(),reference,"PRIVATE","siteCode","parcelIds","tripId","price","POD"))assertFalse(json.contains(secret));
        assertEquals("PUBLIC_TRACKING_1",read.execute(s->tracking.lookup(reference,(r,id,p,at)->List.of())).schemaVersion());
        var coarse=read.execute(s->tracking.lookupLifecycle(reference,(r,id,p,at)->List.of(new Milestone(MilestoneType.HANDOVER_RECORDED,time),new Milestone(MilestoneType.RECEIVING_RECORDED,time.plusSeconds(1)))));
        assertEquals("PUBLIC_TRACKING_3",coarse.schemaVersion());assertEquals(Progress.MOVEMENT_RECORDED,coarse.progress());assertEquals(4,coarse.milestones().size());
        String publicJson=JsonMapper.builder().build().writeValueAsString(coarse);for(String secret:List.of(shipment.toString(),p1.toString(),p2.toString(),reference,"siteCode","parcelIds","tripId","IN_TRANSIT","DELIVERED"))assertFalse(publicJson.contains(secret));
        assertThrows(Failure.class,()->read.execute(s->tracking.lookup(reference,(r,id,p,at)->List.of(new Milestone(MilestoneType.RECEIVING_RECORDED,time)))));
        assertThrows(Failure.class,()->read.execute(s->tracking.lookupLifecycle(reference,(r,id,p,at)->List.of(new Milestone(MilestoneType.RECEIVING_RECORDED,time),new Milestone(MilestoneType.RECEIVING_RECORDED,time)))));
    }
    @Test void retainedProjectionRechecksImmutableBaseAndScopeAndCannotTreatSourceOutageAsEmpty(){
        retainedMode();accepted();
        assertThrows(Failure.class,()->read.execute(s->tracking.lookup(reference,(r,id,p,at)->{throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);})));
        assertThrows(Failure.class,()->read.execute(s->tracking.lookup(reference,(r,id,p,at)->List.of(new Milestone(MilestoneType.HANDOVER_RECORDED,booked.minusSeconds(1))))));
        // H2-only adversarial mutation fixture; actual PostgreSQL boundary enforces
        // read-only. The before/after owning-set check must independently fail.
        assertThrows(Failure.class,()->read.execute(s->tracking.lookup(reference,(r,id,p,at)->{
            jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",UUID.randomUUID(),shipment);
            return List.of(new Milestone(MilestoneType.HANDOVER_RECORDED,booked.plusSeconds(20)));
        })));
    }
    @Test void retainedModeRequiresReadOnlyPhysicalReadCommittedAndInvalidReferencesNeverReachSource(){
        retainedMode();accepted();var calls=new java.util.concurrent.atomic.AtomicInteger();
        RetainedMilestones retained=(r,id,p,at)->{calls.incrementAndGet();return List.of();};
        read.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertEquals(Progress.AT_STATION,lookup().progress(),"V1 snapshot remains supported");
        assertThrows(Failure.class,()->read.execute(s->tracking.lookup(reference,retained)));
        read.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        for(String invalid:List.of(shipment.toString(),"AP-SIM-"+shipment.toString().replace("-",""),"APT-"+"b".repeat(64)))assertThrows(Failure.class,()->read.execute(s->tracking.lookup(invalid,retained)));
        assertThrows(Failure.class,()->write.execute(s->tracking.lookup(reference,retained)));assertEquals(0,calls.get());
    }
    private void accepted(){jdbc.update("INSERT INTO orders.pilot_tracking_event VALUES(?,?,'CARRIER_ACCEPTED_AT_STATION',?)",event,shipment,Timestamp.from(booked.plusSeconds(10)));jdbc.update("INSERT INTO orders.pilot_parcel_event VALUES(?,?,?),(?,?,?)",event,p1,shipment,event,p2,shipment);}
    @Test void genuineShapeProgressUsesExactWholeParcelSetAndNoPrivateFields(){
        assertEquals(Progress.BOOKED,lookup().progress());accepted();View result=lookup();assertEquals(Progress.AT_STATION,result.progress());assertEquals(2,result.milestones().size());
        var json=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(result));
        assertEquals(Set.of("schemaVersion","progress","milestones","simulation"),json.propertyNames());
        for(var m:json.get("milestones"))assertEquals(Set.of("type","occurredAt"),m.propertyNames());
        assertFalse(json.toString().contains(shipment.toString()));assertFalse(json.toString().contains("PRIVATE"));assertFalse(json.toString().contains(reference));
    }
    @Test void partialForeignOrInconsistentSourceFailsUnavailableInsteadOfFalseProgress(){
        accepted();jdbc.update("DELETE FROM orders.pilot_parcel_event WHERE parcel_id=?",p2);assertEquals(Code.PUBLIC_TRACKING_UNAVAILABLE,assertThrows(Failure.class,this::lookup).code);
        jdbc.update("INSERT INTO orders.pilot_parcel_event VALUES(?,?,?)",event,UUID.randomUUID(),shipment);assertThrows(Failure.class,this::lookup);
        jdbc.update("UPDATE orders.pilot_tracking_event SET event_type='MANIFEST_SEALED'");assertThrows(Failure.class,this::lookup);
    }
    @Test void publicCredentialNeverDecodesInternalOrLegacyIdentifiers(){
        for(String value:List.of(shipment.toString(),"AP-SIM-"+shipment.toString().replace("-",""),"APT-"+"b".repeat(64),"' OR TRUE --"))
            assertEquals(Code.LOOKUP_NOT_FOUND,assertThrows(Failure.class,()->read.execute(s->tracking.lookup(value))).code);
    }
    @Test void disabledUnjoinedAndWritableTransactionsCannotReadPublicProjection(){
        assertThrows(Failure.class,()->tracking.lookup(reference));
        assertThrows(Failure.class,()->write.execute(s->tracking.lookup(reference)));
        assertThrows(Failure.class,()->read.execute(s->new JdbcPublicShipmentTracking(source,handling,false).lookup(reference)));
    }
    @Test void referenceDisclosureRequiresExistingOwnerOrBusinessScopeAndRechecks(){
        var personal=mock(ShippingDrafts.Access.class);var business=mock(BusinessPreparations.Access.class);
        assertEquals(reference,write.execute(s->tracking.personalReference(personal,shipment)).reference());verify(handling).self(personal,shipment);verify(personal,times(2)).requireCurrent();
        jdbc.update("UPDATE orders.pilot_shipment SET owner_type='BUSINESS'");
        assertEquals(Progress.BOOKED,lookup().progress());
        assertEquals(reference,write.execute(s->tracking.businessReference(business,shipment)).reference());verify(handling).businessSelf(business,shipment);verify(business,times(2)).requireCurrent();
        when(handling.self(personal,shipment)).thenThrow(new PilotBookingFailure(PilotBookingFailure.Code.RESOURCE_NOT_FOUND));
        assertThrows(PilotBookingFailure.class,()->write.execute(s->tracking.personalReference(personal,shipment)));
        doThrow(new SecurityException("REVOKED")).when(business).requireCurrent();assertThrows(SecurityException.class,()->write.execute(s->tracking.businessReference(business,shipment)));
    }
    @Test void unapprovedOwnersNeverDiscloseGeneratedReferencesOrReachPublicMilestones(){
        retainedMode();
        accepted();
        var personal=mock(ShippingDrafts.Access.class);
        var business=mock(BusinessPreparations.Access.class);
        var retained=mock(RetainedMilestones.class);
        for (String owner : new String[]{"WALK_IN", "UNKNOWN", null}) {
            jdbc.update("UPDATE orders.pilot_shipment SET owner_type=?",owner);
            assertEquals(Code.LOOKUP_NOT_FOUND,assertThrows(Failure.class,this::lookup).code);
            assertEquals(Code.LOOKUP_NOT_FOUND,assertThrows(Failure.class,
                ()->read.execute(s->tracking.lookupDelivery(reference,retained))).code);
            assertThrows(Failure.class,()->write.execute(s->tracking.personalReference(personal,shipment)));
            assertThrows(Failure.class,()->write.execute(s->tracking.businessReference(business,shipment)));
        }
        verifyNoInteractions(retained);
    }
    @Test void ownerReferenceCannotCrossPersonalAndBusinessEvenWhenHandlingReturns(){
        var personal=mock(ShippingDrafts.Access.class);
        var business=mock(BusinessPreparations.Access.class);
        assertThrows(Failure.class,()->write.execute(s->tracking.businessReference(business,shipment)));
        jdbc.update("UPDATE orders.pilot_shipment SET owner_type='BUSINESS'");
        assertThrows(Failure.class,()->write.execute(s->tracking.personalReference(personal,shipment)));
    }
    @Test void repeatedReadCannotGenerateReferenceEventCustodyOrFinancialEffects(){
        accepted();var first=lookup();assertEquals(first,lookup());assertEquals(reference,jdbc.queryForObject("SELECT public_tracking_reference FROM orders.pilot_shipment",String.class));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel_event",Integer.class));verifyNoInteractions(handling);
    }

    @Test void deliveryVersionPublishesOnlyWholeSetCoarseFactAndPreservesLegacyVersions()throws Exception{
        retainedMode();accepted();var at=booked.plusSeconds(30);
        var result=read.execute(s->tracking.lookupDelivery(reference,(r,id,parcels,acceptedAt)->{
            assertEquals(Set.of(p1,p2),parcels);assertEquals(shipment,id);
            return List.of(new Milestone(MilestoneType.RECEIVING_RECORDED,at.plusSeconds(1)),new Milestone(MilestoneType.DELIVERY_CONFIRMED,at));
        }));
        assertEquals("PUBLIC_TRACKING_4",result.schemaVersion());assertEquals(Progress.DELIVERED,result.progress());assertEquals(at,result.milestones().getLast().occurredAt());
        var json=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(result));assertEquals(Set.of("schemaVersion","progress","milestones","simulation"),json.propertyNames());
        for(var event:json.get("milestones"))assertEquals(Set.of("type","occurredAt"),event.propertyNames());
        for(String value:List.of(shipment.toString(),p1.toString(),p2.toString(),reference,"siteCode","parcelIds","podId","price"))assertFalse(json.toString().contains(value));
        assertThrows(Failure.class,()->read.execute(s->tracking.lookupLifecycle(reference,(r,id,p,a)->List.of(new Milestone(MilestoneType.DELIVERY_CONFIRMED,at)))));
    }
    @Test void deliveryVersionRejectsDuplicateNonfinalAndUnavailableFactsWithoutChangingKnownReferenceBehavior(){
        retainedMode();accepted();var at=booked.plusSeconds(30);
        var incomplete=read.execute(s->tracking.lookupDelivery(reference,(r,id,p,a)->List.of(new Milestone(MilestoneType.RECEIVING_RECORDED,at))));
        assertEquals("PUBLIC_TRACKING_4",incomplete.schemaVersion());assertEquals(Progress.MOVEMENT_RECORDED,incomplete.progress());
        for(var bad:List.of(List.of(new Milestone(MilestoneType.DELIVERY_CONFIRMED,at),new Milestone(MilestoneType.DELIVERY_CONFIRMED,at)),List.of(new Milestone(MilestoneType.DELIVERY_CONFIRMED,at),new Milestone(MilestoneType.RECEIVING_RECORDED,at))))
            assertThrows(Failure.class,()->read.execute(s->tracking.lookupDelivery(reference,(r,id,p,a)->bad)));
        assertThrows(Failure.class,()->read.execute(s->tracking.lookupDelivery(reference,(r,id,p,a)->{throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);})));
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(Code.LOOKUP_NOT_FOUND,assertThrows(Failure.class,()->read.execute(s->tracking.lookupDelivery(shipment.toString(),(r,id,p,a)->{calls.incrementAndGet();return List.of();}))).code);assertEquals(0,calls.get());
    }
}
