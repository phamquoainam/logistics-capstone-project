package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.orders.api.StationParcelReads.*;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Owning read fixtures only; native assignment/admission remains the producer's proof. */
class DeliveryAssignmentLabelReadsTests {
    private JdbcDataSource source;private JdbcTemplate jdbc;private TransactionTemplate tx;private JdbcStationParcelReads reads;
    private final UUID personal=UUID.randomUUID(),business=UUID.randomUUID(),p1=UUID.randomUUID(),p2=UUID.randomUUID(),b1=UUID.randomUUID();
    @BeforeEach void setup(){
        source=new JdbcDataSource();source.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE SCHEMA orders");
        jdbc.execute("CREATE TABLE orders.pilot_shipment(id UUID PRIMARY KEY,booking_state VARCHAR,private_contact VARCHAR)");
        jdbc.execute("CREATE TABLE orders.pilot_parcel(id UUID PRIMARY KEY,shipment_id UUID)");
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,'CONFIRMED','PRIVATE-MUST-NOT-LEAVE')",personal);
        jdbc.update("INSERT INTO orders.pilot_shipment VALUES(?,'CONFIRMED','PRIVATE-MUST-NOT-LEAVE')",business);
        for(var b:refs())jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",b.parcelId(),b.shipmentId());
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);reads=new JdbcStationParcelReads(source,true);
    }
    private List<Binding> refs(){return List.of(new Binding(b1,business),new Binding(p2,personal),new Binding(p1,personal));}
    private DeliveryAssignmentAccess access(Set<Binding> allowed){return new DeliveryAssignmentAccess(){
        public void requireCurrent(Object actual){assertInstanceOf(ConnectionHolder.class,actual);assertSame(TransactionSynchronizationManager.getResource(source),actual);}
        public void requireAssigned(Binding b){if(!allowed.contains(b))throw new SecurityException("NOT_IN_CURRENT_OWN_ASSIGNMENT");}
    };}
    @Test void immutablePersonalBusinessLabelsPreserveOrderPrivacyAndRecords(){
        var bindings=refs();var before=jdbc.queryForList("SELECT * FROM orders.pilot_parcel ORDER BY id");
        var rows=tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),bindings));
        assertEquals(bindings.stream().map(Binding::parcelId).toList(),rows.stream().map(Label::parcelId).toList());
        var json=JsonMapper.builder().build();
        for(var row:rows){assertEquals(PilotLabelRenderer.barcode(row.parcelId()),row.barcode());assertEquals(Set.of("parcelId","shipmentId","barcode"),json.readTree(json.writeValueAsString(row)).propertyNames());}
        assertThrows(UnsupportedOperationException.class,()->rows.clear());
        assertEquals(before,jdbc.queryForList("SELECT * FROM orders.pilot_parcel ORDER BY id"));
    }
    @Test void foreignMissingUnconfirmedAndDuplicateBindingsDenyWholeBatch(){
        var bindings=refs();assertThrows(SecurityException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.of(bindings.getFirst())),bindings)));
        var foreign=new Binding(p1,business);assertThrows(IllegalStateException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.of(foreign)),List.of(foreign))));
        var missing=new Binding(UUID.randomUUID(),personal);var partial=List.of(bindings.getFirst(),missing);assertThrows(IllegalStateException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(partial)),partial)));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),List.of(bindings.getFirst(),bindings.getFirst()))));
        assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),List.of(new Binding(p1,personal),new Binding(p1,business)))));
        jdbc.update("UPDATE orders.pilot_shipment SET booking_state='DRAFT' WHERE id=?",personal);assertThrows(IllegalStateException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),bindings)));
    }
    @Test void exactHundredIsNotTruncatedAndMalformedOrOversizedBatchesAreRejected(){
        var bindings=new ArrayList<Binding>();for(int i=0;i<100;i++){var b=new Binding(UUID.randomUUID(),personal);bindings.add(b);jdbc.update("INSERT INTO orders.pilot_parcel VALUES(?,?)",b.parcelId(),personal);}
        assertEquals(100,tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),bindings)).size());
        bindings.add(new Binding(UUID.randomUUID(),personal));assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(access(Set.copyOf(bindings)),bindings)));
        var allowed=access(Set.copyOf(refs()));assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(allowed,null)));
        for(var b:Arrays.asList(null,new Binding(null,personal),new Binding(p1,null),new Binding(new UUID(0,0),personal),new Binding(p1,new UUID(0,0))))assertThrows(IllegalArgumentException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(allowed,Collections.singletonList(b))));
        var current=new AtomicInteger();var empty=new DeliveryAssignmentAccess(){public void requireCurrent(Object resource){allowed.requireCurrent(resource);current.incrementAndGet();}public void requireAssigned(Binding b){fail("Empty batch cannot invent a binding");}};
        assertTrue(tx.execute(s->reads.deliveryAssignmentLabels(empty,List.of())).isEmpty());assertTrue(current.get()>=2);
    }
    @Test void unjoinedWrongIsolationDisabledAndForeignThreadCannotRead(){
        var allowed=access(Set.copyOf(refs()));assertThrows(IllegalStateException.class,()->reads.deliveryAssignmentLabels(allowed,refs()));
        assertThrows(IllegalStateException.class,()->tx.execute(s->new JdbcStationParcelReads(source,false).deliveryAssignmentLabels(allowed,refs())));
        assertThrows(IllegalStateException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(null,refs())));
        var other=new TransactionTemplate(new DataSourceTransactionManager(source));other.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(IllegalStateException.class,()->other.execute(s->reads.deliveryAssignmentLabels(allowed,refs())));
        tx.execute(s->{
            Object original=TransactionSynchronizationManager.getResource(source);
            try(var replacement=source.getConnection()){
                var swapped=new DeliveryAssignmentAccess(){public void requireCurrent(Object r){assertSame(original,r);TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,new ConnectionHolder(replacement));}public void requireAssigned(Binding b){fail("Substituted resource must deny before binding lookup");}};
                try{assertThrows(IllegalStateException.class,()->reads.deliveryAssignmentLabels(swapped,refs()));}
                finally{TransactionSynchronizationManager.unbindResource(source);TransactionSynchronizationManager.bindResource(source,original);}
            }catch(java.sql.SQLException failure){throw new AssertionError(failure);}
            return null;
        });
        var error=new AtomicReference<Throwable>();tx.execute(s->{var thread=new Thread(()->{try{reads.deliveryAssignmentLabels(allowed,refs());}catch(Throwable t){error.set(t);}});thread.start();try{thread.join();}catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}return null;});assertInstanceOf(IllegalStateException.class,error.get());
    }
    @Test void reassignedOrRevokedProofFailsBeforeReturnAndPrivateIssuerChecksCommit(){
        var allowed=access(Set.copyOf(refs()));var checks=new AtomicInteger();var revoked=new DeliveryAssignmentAccess(){public void requireCurrent(Object r){allowed.requireCurrent(r);if(checks.incrementAndGet()>1)throw new SecurityException("REVOKED_NATIVE_READ");}public void requireAssigned(Binding b){allowed.requireAssigned(b);}};
        assertThrows(SecurityException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(revoked,refs())));
        var bound=new AtomicInteger();var reassigned=new DeliveryAssignmentAccess(){public void requireCurrent(Object r){allowed.requireCurrent(r);}public void requireAssigned(Binding b){allowed.requireAssigned(b);if(bound.incrementAndGet()>refs().size())throw new SecurityException("ASSIGNMENT_VERSION_CHANGED");}};
        assertThrows(SecurityException.class,()->tx.execute(s->reads.deliveryAssignmentLabels(reassigned,refs())));
        // An expired public callback must not be retained by the Orders reader.
        // Native issuer owns private commit-time revalidation on that transaction.
        boolean[] publicLive={true};
        assertDoesNotThrow(()->tx.execute(s->{
            var issued=new DeliveryAssignmentAccess(){public void requireCurrent(Object r){if(!publicLive[0])throw new SecurityException("PUBLIC_VIEW_EXPIRED");allowed.requireCurrent(r);}public void requireAssigned(Binding b){allowed.requireAssigned(b);}};
            assertEquals(3,reads.deliveryAssignmentLabels(issued,refs()).size());publicLive[0]=false;return null;
        }));
        boolean[] live={true},current={true};
        assertThrows(SecurityException.class,()->tx.execute(s->{
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){if(!current[0])throw new SecurityException("LATE_ASSIGNMENT_REVOKED");}});
            var issued=new DeliveryAssignmentAccess(){public void requireCurrent(Object r){if(!live[0])throw new SecurityException("PUBLIC_VIEW_EXPIRED");allowed.requireCurrent(r);}public void requireAssigned(Binding b){allowed.requireAssigned(b);}};
            assertEquals(3,reads.deliveryAssignmentLabels(issued,refs()).size());live[0]=false;current[0]=false;return null;
        }));
    }
    @Test void legacyProviderFailsClosedInsteadOfReusingOtherProofFamilies(){
        StationParcelReads legacy=new StationParcelReads(){public List<Parcel> get(Access a,List<Binding>b){throw new AssertionError("No held projection fallback");}public Optional<Binding> resolve(Access a,String b){throw new AssertionError("No locator fallback");}};
        assertThrows(IllegalStateException.class,()->legacy.deliveryAssignmentLabels(access(Set.copyOf(refs())),refs()));
    }
}
