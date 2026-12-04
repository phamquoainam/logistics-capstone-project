package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class StationParcelReadsTests {
    private JdbcDataSource source;private JdbcTemplate jdbc;private TransactionTemplate tx;private JdbcStationParcelReads reads;
    private final UUID personal=UUID.randomUUID(),business=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID(),b1=UUID.randomUUID();
    private final Instant at=Instant.parse("2026-12-03T01:00:00Z");
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA orders");jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID PRIMARY KEY,owner_type VARCHAR,booking_state VARCHAR,private_contact VARCHAR)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY,shipment_id UUID)");
        jdbc.execute("CREATE TABLE orders.pilot_tracking_event(id UUID PRIMARY KEY,shipment_id UUID,version BIGINT,event_type VARCHAR,occurred_at TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel_event(parcel_id UUID PRIMARY KEY,shipment_id UUID,event_id UUID,event_type VARCHAR,occurred_at TIMESTAMP WITH TIME ZONE)");
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));reads=new JdbcStationParcelReads(source,true);
        shipment(personal,"PERSONAL",List.of(p1,p2));shipment(business,"BUSINESS",List.of(b1));
    }
    private void shipment(UUID id,String kind,List<UUID> parcels){
        UUID event=UUID.randomUUID();jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,?,'CONFIRMED','PRIVATE-CONTACT-MUST-NOT-LEAVE-ORDERS')",id,kind);
        jdbc.update("INSERT INTO orders.pilot_tracking_event VALUES(?,?,1,'CARRIER_ACCEPTED_AT_STATION',?)",event,id,Timestamp.from(at));
        for(UUID parcel:parcels){jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",parcel,id);jdbc.update("INSERT INTO orders.pilot_parcel_event VALUES(?,?,?,'CARRIER_ACCEPTED_AT_STATION',?)",parcel,id,event,Timestamp.from(at));}
    }
    private <T>T inTx(Supplier<T> work){return tx.execute(status->work.get());}
    private Access access(Set<Binding> allowed){return new Access(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireHeld(Binding binding){if(!allowed.contains(binding))throw new SecurityException("NOT_HELD_AT_CURRENT_SITE");}
    };}
    private List<Binding> refs(){return List.of(new Binding(b1,business),new Binding(p2,personal),new Binding(p1,personal));}
    // Component fixture only; genuine issued receipt/actor/key/site proof remains Dispatch's responsibility.
    private RecordedAccess recorded(Set<Binding> allowed){return new RecordedAccess(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireRecorded(Binding binding){if(!allowed.contains(binding))throw new SecurityException("NOT_IN_OWN_ORIGINAL_RECEIPT");}
    };}
    private OriginTransferAccess originTransfer(Set<Binding> allowed){return new OriginTransferAccess(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireCommittedBinding(Binding binding){if(!allowed.contains(binding))throw new SecurityException("NOT_IN_ORIGIN_COMMITTED_TRANSFER");}
    };}
    private ExpectedTransferAccess expectedTransfer(Set<Binding> allowed){return new ExpectedTransferAccess(){
        public void requireCurrent(Object physical){assertInstanceOf(ConnectionHolder.class,physical);assertSame(TransactionSynchronizationManager.getResource(source),physical);}
        public void requireExpectedBinding(Binding b){if(!allowed.contains(b))throw new SecurityException("NOT_IN_EXPECTED_INCOMING_TRIP");}
    };}
    @Test void expectedIncomingTripLabelsPreserveExactIdentityWithoutInventingDestinationPossession(){
        var refs=refs();var original=inTx(()->reads.labels(access(Set.copyOf(refs)),refs));
        jdbc.update("DELETE FROM orders.pilot_parcel_event");jdbc.update("DELETE FROM orders.pilot_tracking_event");
        var rows=inTx(()->reads.expectedTransferLabels(expectedTransfer(Set.copyOf(refs)),refs));assertEquals(original,rows);
        assertFalse(Access.class.isAssignableFrom(ExpectedTransferAccess.class));assertFalse(RecordedAccess.class.isAssignableFrom(ExpectedTransferAccess.class));assertFalse(OriginTransferAccess.class.isAssignableFrom(ExpectedTransferAccess.class));
        for(var row:rows)assertEquals(Set.of("parcelId","shipmentId","barcode"),JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(row)).propertyNames());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
    }
    @Test void expectedTripRequiresPhysicalCurrentExactMembershipAndWholeReadDenial(){
        var refs=refs();var allowed=expectedTransfer(Set.copyOf(refs));
        assertThrows(IllegalStateException.class,()->reads.expectedTransferLabels(allowed,refs));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcStationParcelReads(source,false).expectedTransferLabels(allowed,refs)));
        assertThrows(IllegalStateException.class,()->inTx(()->reads.expectedTransferLabels(null,refs)));
        var wrongIsolation=new TransactionTemplate(new DataSourceTransactionManager(source));wrongIsolation.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->wrongIsolation.execute(s->reads.expectedTransferLabels(allowed,refs)));
        assertThrows(SecurityException.class,()->inTx(()->reads.expectedTransferLabels(expectedTransfer(Set.of(refs.getFirst())),refs)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.expectedTransferLabels(allowed,List.of(refs.getFirst(),refs.getFirst()))));
        var missing=List.of(refs.getFirst(),new Binding(UUID.randomUUID(),personal));assertThrows(IllegalStateException.class,()->inTx(()->reads.expectedTransferLabels(expectedTransfer(Set.copyOf(missing)),missing)));
        var wrong=new Binding(p1,business);assertThrows(IllegalStateException.class,()->inTx(()->reads.expectedTransferLabels(expectedTransfer(Set.of(wrong)),List.of(wrong))));
        var tooMany=new ArrayList<Binding>();for(int i=0;i<101;i++)tooMany.add(new Binding(UUID.randomUUID(),personal));assertThrows(IllegalArgumentException.class,()->inTx(()->reads.expectedTransferLabels(allowed,tooMany)));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='DRAFT' WHERE id=?",personal);assertThrows(IllegalStateException.class,()->inTx(()->reads.expectedTransferLabels(allowed,refs)));jdbc.update("UPDATE orders.pilot_shipment SET booking_state='CONFIRMED' WHERE id=?",personal);
        int[] calls={0};ExpectedTransferAccess revoked=new ExpectedTransferAccess(){public void requireCurrent(Object p){allowed.requireCurrent(p);if(++calls[0]>1)throw new SecurityException("EXPECTED_SCOPE_REVOKED");}public void requireExpectedBinding(Binding b){allowed.requireExpectedBinding(b);}};
        assertThrows(SecurityException.class,()->inTx(()->reads.expectedTransferLabels(revoked,refs)));
        int[] bound={0};ExpectedTransferAccess changed=new ExpectedTransferAccess(){public void requireCurrent(Object p){allowed.requireCurrent(p);}public void requireExpectedBinding(Binding b){allowed.requireExpectedBinding(b);if(++bound[0]>refs.size())throw new SecurityException("EXPECTED_TRIP_BINDING_CHANGED");}};
        assertThrows(SecurityException.class,()->inTx(()->reads.expectedTransferLabels(changed,refs)));
    }
    @Test void originTransferDetailLabelsDoNotClaimCurrentHoldOrOwnOperationReceipt(){
        var refs=refs();var original=inTx(()->reads.labels(access(Set.copyOf(refs)),refs));
        jdbc.update("DELETE FROM orders.pilot_parcel_event");jdbc.update("DELETE FROM orders.pilot_tracking_event");
        assertThrows(SecurityException.class,()->inTx(()->reads.labels(access(Set.of()),refs)));
        assertThrows(SecurityException.class,()->inTx(()->reads.recordedLabels(recorded(Set.of()),refs)));
        var rows=inTx(()->reads.originTransferLabels(originTransfer(Set.copyOf(refs)),refs));assertEquals(original,rows);
        assertFalse(Access.class.isAssignableFrom(OriginTransferAccess.class));assertFalse(RecordedAccess.class.isAssignableFrom(OriginTransferAccess.class));
        var json=JsonMapper.builder().build();for(var row:rows)assertEquals(Set.of("parcelId","shipmentId","barcode"),json.readTree(json.writeValueAsString(row)).propertyNames());
        assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
    }
    @Test void originTransferDetailRequiresCurrentExactOriginCommittedSetAndPhysicalProof(){
        var refs=refs();var allowed=originTransfer(Set.copyOf(refs));
        assertThrows(IllegalStateException.class,()->reads.originTransferLabels(allowed,refs));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcStationParcelReads(source,false).originTransferLabels(allowed,refs)));
        assertThrows(IllegalStateException.class,()->inTx(()->reads.originTransferLabels(null,refs)));
        assertThrows(SecurityException.class,()->inTx(()->reads.originTransferLabels(originTransfer(Set.of(refs.getFirst())),refs)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.originTransferLabels(allowed,List.of(refs.getFirst(),refs.getFirst()))));
        var partial=List.of(refs.getFirst(),new Binding(UUID.randomUUID(),personal));assertThrows(IllegalStateException.class,()->inTx(()->reads.originTransferLabels(originTransfer(Set.copyOf(partial)),partial)));
        int[] current={0};OriginTransferAccess expired=new OriginTransferAccess(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);if(++current[0]>1)throw new SecurityException("ORIGIN_TRANSFER_READ_REVOKED");}public void requireCommittedBinding(Binding b){allowed.requireCommittedBinding(b);}};
        assertThrows(SecurityException.class,()->inTx(()->reads.originTransferLabels(expired,refs)));
        int[] recorded={0};OriginTransferAccess changed=new OriginTransferAccess(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);}public void requireCommittedBinding(Binding b){allowed.requireCommittedBinding(b);if(++recorded[0]>refs.size())throw new SecurityException("COMMITTED_TRANSFER_BINDING_CHANGED");}};
        assertThrows(SecurityException.class,()->inTx(()->reads.originTransferLabels(changed,refs)));
    }
    @Test void recordedLabelsPreserveOriginalReceiptIdentityWithoutCurrentCustodyClaim(){
        var refs=refs();var original=inTx(()->reads.labels(access(Set.copyOf(refs)),refs));
        jdbc.update("DELETE FROM orders.pilot_parcel_event");jdbc.update("DELETE FROM orders.pilot_tracking_event");
        assertThrows(SecurityException.class,()->inTx(()->reads.labels(access(Set.of()),refs)));
        assertThrows(IllegalStateException.class,()->inTx(()->reads.get(access(Set.copyOf(refs)),refs)));
        var rows=inTx(()->reads.recordedLabels(recorded(Set.copyOf(refs)),refs));assertEquals(original,rows);
        assertEquals(refs.stream().map(Binding::parcelId).toList(),rows.stream().map(Label::parcelId).toList());
        var json=JsonMapper.builder().build();for(var row:rows)assertEquals(Set.of("parcelId","shipmentId","barcode"),json.readTree(json.writeValueAsString(row)).propertyNames());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
    }
    @Test void recordedLabelsRequirePhysicalCurrentOwnReceiptProofBeforeAndAfterRead(){
        var refs=refs();var allowed=recorded(Set.copyOf(refs));
        assertThrows(IllegalStateException.class,()->reads.recordedLabels(allowed,refs));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcStationParcelReads(source,false).recordedLabels(allowed,refs)));
        assertThrows(IllegalStateException.class,()->inTx(()->reads.recordedLabels(null,refs)));
        var wrongIsolation=new TransactionTemplate(new DataSourceTransactionManager(source));wrongIsolation.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,()->wrongIsolation.execute(status->reads.recordedLabels(allowed,refs)));
        assertThrows(SecurityException.class,()->inTx(()->reads.recordedLabels(recorded(Set.of(refs.getFirst())),refs)));
        int[] current={0};RecordedAccess revoked=new RecordedAccess(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);if(++current[0]>1)throw new SecurityException("REVOKED_ORIGINAL_ACTION_OR_SITE");}public void requireRecorded(Binding b){allowed.requireRecorded(b);}};
        assertThrows(SecurityException.class,()->inTx(()->reads.recordedLabels(revoked,refs)));assertEquals(2,current[0]);
        int[] bound={0};RecordedAccess changed=new RecordedAccess(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);}public void requireRecorded(Binding b){allowed.requireRecorded(b);if(++bound[0]>refs.size())throw new SecurityException("ORIGINAL_RECEIPT_PROOF_CHANGED");}};
        assertThrows(SecurityException.class,()->inTx(()->reads.recordedLabels(changed,refs)));
        assertTrue(inTx(()->reads.recordedLabels(allowed,List.of())).isEmpty());
    }
    @Test void recordedLabelsRejectMalformedPartialForeignAndUnconfirmedBindings(){
        var refs=refs();var allowed=recorded(Set.copyOf(refs));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.recordedLabels(allowed,null)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.recordedLabels(allowed,Arrays.asList((Binding)null))));
        for(var b:List.of(new Binding(null,personal),new Binding(p1,null),new Binding(new UUID(0,0),personal),new Binding(p1,new UUID(0,0))))assertThrows(IllegalArgumentException.class,()->inTx(()->reads.recordedLabels(allowed,List.of(b))));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.recordedLabels(allowed,List.of(refs.getFirst(),refs.getFirst()))));
        var over=new ArrayList<Binding>();for(int i=0;i<101;i++)over.add(new Binding(UUID.randomUUID(),personal));assertThrows(IllegalArgumentException.class,()->inTx(()->reads.recordedLabels(allowed,over)));
        var wrong=new Binding(p1,business);assertThrows(IllegalStateException.class,()->inTx(()->reads.recordedLabels(recorded(Set.of(wrong)),List.of(wrong))));
        var missing=new Binding(UUID.randomUUID(),personal);var partial=List.of(refs.getFirst(),missing);assertThrows(IllegalStateException.class,()->inTx(()->reads.recordedLabels(recorded(Set.copyOf(partial)),partial)));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='DRAFT' WHERE id=?",personal);assertThrows(IllegalStateException.class,()->inTx(()->reads.recordedLabels(allowed,refs)));
    }
    @Test void immutableLabelsExcludeHistoricalStateAndDoNotTreatS1AsCurrentCustody(){
        var refs=refs();var allowed=access(Set.copyOf(refs));
        // Presentation/source fixture only: authoritative holder proof is the
        // caller's live port, never inferred from these historical S1 rows.
        jdbc.update("DELETE FROM orders.pilot_parcel_event");jdbc.update("DELETE FROM orders.pilot_tracking_event");
        var rows=inTx(()->reads.labels(allowed,refs));assertEquals(refs.stream().map(Binding::parcelId).toList(),rows.stream().map(Label::parcelId).toList());
        for(var row:rows){assertEquals(PilotLabelRenderer.barcode(row.parcelId()),row.barcode());var tree=JsonMapper.builder().build().readTree(JsonMapper.builder().build().writeValueAsString(row));assertEquals(Set.of("parcelId","shipmentId","barcode"),tree.propertyNames());}
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));
        assertThrows(IllegalStateException.class,()->inTx(()->reads.get(allowed,refs)));
    }
    @Test void labelReaderPreservesPhysicalCurrentHeldBoundedAndWholeReadDenial(){
        var refs=refs();var allowed=access(Set.copyOf(refs));
        assertThrows(IllegalStateException.class,()->reads.labels(allowed,refs));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcStationParcelReads(source,false).labels(allowed,refs)));
        assertThrows(SecurityException.class,()->inTx(()->reads.labels(access(Set.of(refs.getFirst())),refs)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.labels(allowed,List.of(refs.getFirst(),refs.getFirst()))));
        var over=new ArrayList<Binding>();for(int i=0;i<101;i++)over.add(new Binding(UUID.randomUUID(),personal));assertThrows(IllegalArgumentException.class,()->inTx(()->reads.labels(allowed,over)));
        var mismatched=new Binding(p1,business);assertThrows(IllegalStateException.class,()->inTx(()->reads.labels(access(Set.of(mismatched)),List.of(mismatched))));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.labels(allowed,null)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.labels(allowed,List.of(new Binding(null,personal)))));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.labels(allowed,List.of(new Binding(new UUID(0,0),personal)))));
        assertTrue(inTx(()->reads.labels(allowed,List.of())).isEmpty());
        var missing=new Binding(UUID.randomUUID(),personal);assertThrows(IllegalStateException.class,()->inTx(()->reads.labels(access(Set.of(refs.getFirst(),missing)),List.of(refs.getFirst(),missing))));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='DRAFT' WHERE id=?",personal);
        assertThrows(IllegalStateException.class,()->inTx(()->reads.labels(allowed,refs)));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='CONFIRMED' WHERE id=?",personal);
        int[] checks={0};Access expired=new Access(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);if(++checks[0]>1)throw new SecurityException("EXPIRED");}public void requireHeld(Binding b){allowed.requireHeld(b);}};
        assertThrows(SecurityException.class,()->inTx(()->reads.labels(expired,refs)));
        int[] held={0};Access moved=new Access(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);}public void requireHeld(Binding b){allowed.requireHeld(b);if(++held[0]>refs.size())throw new SecurityException("HOLDER_CHANGED");}};
        assertThrows(SecurityException.class,()->inTx(()->reads.labels(moved,refs)));
    }
    @Test void exactPersonalAndBusinessBindingsReturnSixFieldsInInputOrderWithoutWrites(){
        var refs=refs();var rows=inTx(()->reads.get(access(Set.copyOf(refs)),refs));assertEquals(refs.stream().map(Binding::parcelId).toList(),rows.stream().map(Parcel::parcelId).toList());
        for(var row:rows){assertEquals("AT_STATION",row.parcelState());assertEquals("AT_STATION",row.handlingState());assertEquals(1,row.handlingVersion());assertEquals(PilotLabelRenderer.barcode(row.parcelId()),row.barcode());}
        var json=JsonMapper.builder().build();var tree=json.readTree(json.writeValueAsString(rows.getFirst()));assertEquals(Set.of("parcelId","shipmentId","barcode","parcelState","handlingState","handlingVersion"),tree.propertyNames());
        assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_parcel",Integer.class));assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.pilot_tracking_event",Integer.class));
    }
    @Test void requireActualJoinedPhysicalResourceAndCurrentAuthorityBeforeAndAfterDisclosure(){
        var refs=refs();assertThrows(IllegalStateException.class,()->reads.get(access(Set.copyOf(refs)),refs));
        assertThrows(IllegalStateException.class,()->inTx(()->new JdbcStationParcelReads(source,false).get(access(Set.copyOf(refs)),refs)));
        int[] calls={0};var current=access(Set.copyOf(refs));Access revoked=new Access(){public void requireCurrent(Object resource){current.requireCurrent(resource);if(++calls[0]>1)throw new SecurityException("REVOKED");}public void requireHeld(Binding b){current.requireHeld(b);}};
        assertThrows(SecurityException.class,()->inTx(()->reads.get(revoked,refs)));assertEquals(2,calls[0]);
    }
    @Test void currentHolderMustMatchEveryInputAndBeRecheckedAfterProjection(){
        var refs=refs();assertThrows(SecurityException.class,()->inTx(()->reads.get(access(Set.of(refs.getFirst())),refs)));
        int[] checks={0};Access released=new Access(){public void requireCurrent(Object r){assertInstanceOf(ConnectionHolder.class,r);}public void requireHeld(Binding b){if(++checks[0]>refs.size())throw new SecurityException("CUSTODY_CHANGED");}};
        assertThrows(SecurityException.class,()->inTx(()->reads.get(released,refs)));
    }
    @Test void boundedDistinctExactBindingsAndMissingSourceFailWholeRead(){
        var refs=refs();var allowed=access(Set.copyOf(refs));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.get(allowed,List.of(refs.getFirst(),refs.getFirst()))));
        var over=new ArrayList<Binding>();for(int i=0;i<101;i++)over.add(new Binding(UUID.randomUUID(),personal));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.get(allowed,over)));
        assertThrows(IllegalArgumentException.class,()->inTx(()->reads.get(allowed,List.of(new Binding(null,personal)))));
        var mismatch=new Binding(p1,business);assertThrows(IllegalStateException.class,()->inTx(()->reads.get(access(Set.of(mismatch)),List.of(mismatch))));
        var missing=new Binding(UUID.randomUUID(),personal);assertThrows(IllegalStateException.class,()->inTx(()->reads.get(access(Set.of(missing)),List.of(missing))));
        assertTrue(inTx(()->reads.get(allowed,List.of())).isEmpty());
    }
    @Test void incompleteOrContradictoryShipmentAcceptanceCannotInventAtStation(){
        var ref=new Binding(p1,personal);var allowed=access(Set.of(ref));
        jdbc.update("DELETE FROM orders.pilot_parcel_event WHERE parcel_id=?",p2);
        assertThrows(IllegalStateException.class,()->inTx(()->reads.get(allowed,List.of(ref))));
        jdbc.update("UPDATE orders.pilot_tracking_event SET version=2 WHERE shipment_id=?",personal);
        assertThrows(IllegalStateException.class,()->inTx(()->reads.get(allowed,List.of(ref))));
    }
    @Test void exactBarcodeResolverNeverReturnsForeignHeldReferenceAndUnknownIsEmpty(){
        var ref=new Binding(p1,personal);var allowed=access(Set.of(ref));
        assertEquals(Optional.of(ref),inTx(()->reads.resolve(allowed,PilotLabelRenderer.barcode(p1))));
        assertEquals(Optional.empty(),inTx(()->reads.resolve(allowed,PilotLabelRenderer.barcode(UUID.randomUUID()))));
        assertThrows(SecurityException.class,()->inTx(()->reads.resolve(allowed,PilotLabelRenderer.barcode(b1))));
        assertThrows(RuntimeException.class,()->inTx(()->reads.resolve(allowed,"arbitrary-barcode")));
    }
}
