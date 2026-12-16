package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Deliberately synthetic H2 read-projection fixtures; no migration/writer,
 * native release, photo/AV or genuine completion acceptance is claimed. */
public class CompletedDeliveryOccurrencesTests {
    // H2-only syntax shims for decoder compatibility tests. These do not model
    // advisory locking; PostgreSQL contention/currentness proof remains separate.
    public static long fixtureHash(String key,long seed){return key.hashCode()+seed;}
    public static int fixtureSharedLock(long key){return 0;}
    private static void decoderLockSyntax(JdbcTemplate sql){
        sql.execute("CREATE ALIAS pg_catalog.hashtextextended FOR \"com.elogistic.backend.orders.internal.infrastructure.CompletedDeliveryOccurrencesTests.fixtureHash\"");
        sql.execute("CREATE ALIAS pg_catalog.pg_advisory_xact_lock_shared FOR \"com.elogistic.backend.orders.internal.infrastructure.CompletedDeliveryOccurrencesTests.fixtureSharedLock\"");
    }
    DriverManagerDataSource ds;JdbcTemplate jdbc;TransactionTemplate tx;UUID catalog;
    @BeforeEach void setup(){
        ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        jdbc.execute("CREATE SCHEMA orders");decoderLockSyntax(jdbc);
        jdbc.execute("CREATE TABLE orders.terminal_delivery_source(reference UUID,revision BIGINT,environment TEXT,schema_version TEXT,policy_reference TEXT,policy_version TEXT)");
        jdbc.execute("CREATE TABLE orders.delivery_attempt(id UUID,event_id UUID,source_position BIGINT,source_schema TEXT,actor_id UUID,assignment_id UUID,assignment_version BIGINT,release_movement_id UUID,parcel_id UUID,shipment_id UUID,accepted_pod_id UUID,result_version BIGINT,outcome TEXT,occurred_at TIMESTAMP WITH TIME ZONE,environment TEXT)");
        jdbc.execute("CREATE TABLE orders.delivery_pod_evidence(id UUID,reservation_id UUID,server_object_id UUID,actor_id UUID,environment TEXT,assignment_id UUID,assignment_version BIGINT,parcel_id UUID,shipment_id UUID,actual_mime TEXT,actual_bytes BIGINT,actual_sha256 TEXT,screening_status TEXT,screened_at TIMESTAMP WITH TIME ZONE,accepted_at TIMESTAMP WITH TIME ZONE,retain_until TIMESTAMP WITH TIME ZONE)");
        jdbc.execute("CREATE TABLE orders.delivery_pod_reservation(id UUID,server_object_id UUID,actor_id UUID,environment TEXT,assignment_id UUID,assignment_version BIGINT,parcel_id UUID,shipment_id UUID,declared_mime TEXT,declared_bytes BIGINT,declared_sha256 TEXT)");
        jdbc.execute("CREATE TABLE orders.terminal_delivery_revision(parcel_id UUID,shipment_id UUID,revision BIGINT,source_reference UUID,booking_operation_key UUID,observation TEXT,attempt_id UUID,event_id UUID,occurred_at TIMESTAMP WITH TIME ZONE)");
        catalog=UUID.randomUUID();jdbc.update("INSERT INTO orders.terminal_delivery_source VALUES(?,1,'TEST','TERMINAL_DELIVERY_SOURCE_1','M4-CURRENT-DELIVERY-FACTS-20261206','1')",catalog);
    }
    JdbcCompletedDeliveryOccurrences reader(){return new JdbcCompletedDeliveryOccurrences(ds,"TEST",()->true);}
    record Sample(UUID event,UUID attempt,UUID parcel,UUID shipment,UUID evidence){}
    Sample sample(UUID shipment,long position,Instant at){
        UUID event=UUID.randomUUID(),attempt=UUID.randomUUID(),parcel=UUID.randomUUID(),evidence=UUID.randomUUID(),reservation=evidence,object=UUID.randomUUID(),actor=UUID.randomUUID(),assignment=UUID.randomUUID();Instant accepted=at.minusSeconds(1);String hash="a".repeat(64);
        jdbc.update("INSERT INTO orders.delivery_pod_reservation VALUES(?,?,?,'TEST',?,1,?,?,'image/png',64,?)",reservation,object,actor,assignment,parcel,shipment,hash);
        jdbc.update("INSERT INTO orders.delivery_pod_evidence VALUES(?,?,?,?,'TEST',?,1,?,?,'image/png',64,?,'CLEAN',?,?,?)",evidence,reservation,object,actor,assignment,parcel,shipment,hash,Timestamp.from(accepted),Timestamp.from(accepted),Timestamp.from(accepted.plus(Duration.ofDays(7))));
        jdbc.update("INSERT INTO orders.delivery_attempt VALUES(?,?,?,'DELIVERY_COMPLETED_1',?,?,1,?,?,?, ?,2,'DELIVERED',?,'TEST')",attempt,event,position,actor,assignment,UUID.randomUUID(),parcel,shipment,evidence,Timestamp.from(at));
        jdbc.update("INSERT INTO orders.terminal_delivery_revision VALUES(?,?,2,?,?,'DELIVERED',?,?,?)",parcel,shipment,catalog,UUID.randomUUID(),attempt,event,Timestamp.from(at));
        return new Sample(event,attempt,parcel,shipment,evidence);
    }
    private final UUID group=UUID.randomUUID(), obligation=UUID.randomUUID(), site=UUID.randomUUID();
    private UUID courier;

    private JdbcOriginalCodDeliveryReads codHistory() {
        UUID shipment = UUID.randomUUID();
        var one = sample(shipment, 1, Instant.now());
        sample(shipment, 2, Instant.now());
        var first = tx.execute(s -> reader().find(one.event())).orElseThrow();
        courier = first.courierId();
        var assignment = first.assignment().assignmentId();
        var movement = first.releaseMovementId();
        jdbc.execute("CREATE TABLE orders.pilot_parcel AS SELECT parcel_id AS id,shipment_id FROM orders.delivery_attempt");
        jdbc.execute("""
            CREATE TABLE orders.cod_delivery_attempt(id UUID, obligation_id UUID, revision BIGINT,
                shipment_id UUID, environment TEXT, courier_id UUID, site_id UUID, assignment_id UUID,
                assignment_version BIGINT, release_movement_id UUID)
            """);
        jdbc.update("INSERT INTO orders.cod_delivery_attempt VALUES(?,?,1,?,'TEST',?,?,?,1,?)",
                group,obligation,shipment,courier,site,assignment,movement);
        jdbc.execute("ALTER TABLE orders.delivery_attempt ADD delivered_attested BOOLEAN DEFAULT TRUE");
        for (var table : List.of("delivery_attempt","delivery_pod_reservation","delivery_pod_evidence")) {
            jdbc.execute("ALTER TABLE orders."+table+" ADD site_id UUID");
            jdbc.execute("ALTER TABLE orders."+table+" ADD custody_version BIGINT DEFAULT 4");
            if (!table.equals("delivery_attempt")) jdbc.execute("ALTER TABLE orders."+table+" ADD release_movement_id UUID");
            jdbc.update("UPDATE orders."+table+" SET actor_id=?,assignment_id=?,site_id=?,release_movement_id=?",
                    courier,assignment,site,movement);
        }
        return new JdbcOriginalCodDeliveryReads(ds,"TEST",()->true);
    }

    private final com.elogistic.backend.orders.api.OriginalCodDeliveryReads.Access scope = (resource,env,actor,station,id,debt) -> {
        assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(ds),resource);
        assertEquals("TEST",env);
        assertEquals(courier,actor);
        assertEquals(site,station);
        assertEquals(group,id);
        assertEquals(obligation,debt);
    };

    @Test void originalCodRequiresEveryParcelAndOriginalGroup() {
        var cod = codHistory();
        var items = tx.execute(s -> cod.requireCompleted(scope,courier,site,group,obligation));
        assertEquals(2,items.size());
        assertEquals(2,items.stream().map(i->i.event().attemptId()).distinct().count());
        assertEquals(items,tx.execute(s -> cod.requireCompleted(scope,courier,site,group,obligation)));
        jdbc.update("UPDATE orders.cod_delivery_attempt SET assignment_version=2");
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,
                () -> tx.execute(s -> cod.requireCompleted(scope,courier,site,group,obligation)));
        jdbc.update("UPDATE orders.cod_delivery_attempt SET assignment_version=1");
        jdbc.update("DELETE FROM orders.delivery_pod_evidence WHERE id=?",items.getFirst().podId());
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,
                () -> tx.execute(s -> cod.requireCompleted(scope,courier,site,group,obligation)));
    }

    @Test void originalCodRejectsLostAccessAndChangedProofBeforeCommit() {
        var cod = codHistory();
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,
                () -> cod.requireCompleted(scope,courier,site,group,obligation));
        var calls = new AtomicInteger();
        assertThrows(SecurityException.class, () -> tx.execute(s -> cod.requireCompleted(
                (r,e,c,l,g,o) -> { if (calls.incrementAndGet() == 2) throw new SecurityException(); },
                courier,site,group,obligation)));
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class, () -> tx.executeWithoutResult(s -> {
            var items=cod.requireCompleted(scope,courier,site,group,obligation);
            jdbc.update("UPDATE orders.delivery_pod_reservation SET custody_version=5 WHERE id=?",items.getFirst().podId());
        }));
        assertEquals(2,tx.execute(s -> cod.requireCompleted(scope,courier,site,group,obligation)).size());
    }

    @Test void disabledSourceCannotReturnSuccessfulEmptyHistory(){
        DataSource unused=mock(DataSource.class);var r=new JdbcCompletedDeliveryOccurrences(unused,"TEST",()->false);
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->r.read(0,10));assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->r.find(UUID.randomUUID()));verifyNoInteractions(unused);
    }
    @Test void missingSchemaIsUnavailableForEmptyAndExactEventReads(){
        var empty=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID(),"sa","");var t=new TransactionTemplate(new DataSourceTransactionManager(empty));t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);var r=new JdbcCompletedDeliveryOccurrences(empty,"TEST",()->true);
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->t.execute(s->r.read(0,10)));assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->t.execute(s->r.find(UUID.randomUUID())));
        // Every participating relation must still resolve all selected columns,
        // including the booking key that the event-row projection does not use.
        for(var missing:Map.of("delivery_attempt","source_schema","delivery_pod_evidence","retain_until","delivery_pod_reservation","declared_sha256","terminal_delivery_revision","booking_operation_key").entrySet()){
            setup();jdbc.execute("ALTER TABLE orders."+missing.getKey()+" DROP COLUMN "+missing.getValue());
            assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().read(0,10)));
            assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().find(UUID.randomUUID())));
        }
    }
    @Test void missingApplicableCatalogIsUnavailableEvenWhenPageIsEmpty(){
        jdbc.update("UPDATE orders.terminal_delivery_source SET policy_version='incompatible'");assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().read(0,10)));
    }
    @Test void feedShipmentPagingAndExactFindPreserveRetainedOrderingAndBindings(){
        UUID a=UUID.randomUUID(),b=UUID.randomUUID();Instant at=Instant.parse("2026-12-06T00:00:00Z");Sample one=sample(a,1,at),two=sample(b,2,at.minusSeconds(1)),three=sample(a,3,at.minusSeconds(2));var r=reader();
        var page=tx.execute(s->r.read(0,2));assertEquals(List.of(one.event(),two.event()),page.items().stream().map(CompletedDeliveryOccurrences.Event::id).toList());assertEquals(2,page.nextPosition());
        assertEquals(List.of(three.event()),tx.execute(s->r.read(page.nextPosition(),2)).items().stream().map(CompletedDeliveryOccurrences.Event::id).toList());
        assertEquals(List.of(one.event(),three.event()),tx.execute(s->r.forShipment(a,0,50)).items().stream().map(CompletedDeliveryOccurrences.Event::id).toList());
        var found=tx.execute(s->r.find(two.event())).orElseThrow();assertEquals(b,found.binding().shipmentId());assertEquals(two.parcel(),found.binding().parcelId());assertTrue(tx.execute(s->r.find(UUID.randomUUID())).isEmpty());
    }
    @Test void brokenPodOrTerminalCausalityFailsClosedInsteadOfSilentlyHidingAttempt(){
        var item=sample(UUID.randomUUID(),1,Instant.now());jdbc.update("UPDATE orders.terminal_delivery_revision SET event_id=? WHERE attempt_id=?",UUID.randomUUID(),item.attempt());assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().read(0,10)));
        jdbc.update("UPDATE orders.terminal_delivery_revision SET event_id=? WHERE attempt_id=?",item.event(),item.attempt());
        UUID substituted=UUID.randomUUID();jdbc.update("UPDATE orders.delivery_pod_evidence SET id=? WHERE id=?",substituted,item.evidence());jdbc.update("UPDATE orders.delivery_attempt SET accepted_pod_id=? WHERE id=?",substituted,item.attempt());
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().read(0,10)),"accepted evidence must retain the original reserved podId");
    }
    @Test void expiredBlobMetadataDoesNotEraseRecordedTerminalHistory(){
        var item=sample(UUID.randomUUID(),1,Instant.now().minus(Duration.ofDays(10)));assertEquals(item.event(),tx.execute(s->reader().read(0,10)).items().getFirst().id());
    }
    @Test void matchingButUnsupportedEvidenceMimeCannotBecomeSourceProof(){
        sample(UUID.randomUUID(),1,Instant.now());jdbc.update("UPDATE orders.delivery_pod_evidence SET actual_mime='image/gif'");jdbc.update("UPDATE orders.delivery_pod_reservation SET declared_mime='image/gif'");assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->reader().read(0,10)));
    }
    @Test void queryRequiresOriginalReadCommittedTransactionAndRechecksReadiness(){
        assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->reader().read(0,10));
        var repeated=new TransactionTemplate(new DataSourceTransactionManager(ds));repeated.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->repeated.execute(s->reader().read(0,10)));
        var calls=new AtomicInteger();var changing=new JdbcCompletedDeliveryOccurrences(ds,"TEST",()->calls.incrementAndGet()==1);assertThrows(CompletedDeliveryOccurrences.Unavailable.class,()->tx.execute(s->changing.read(0,10)));
    }
    @Test void invalidCursorLimitAndSelectorAreRejectedBeforeDatabaseAccess(){
        DataSource unused=mock(DataSource.class);var r=new JdbcCompletedDeliveryOccurrences(unused,"TEST",()->true);assertThrows(IllegalArgumentException.class,()->r.read(-1,10));assertThrows(IllegalArgumentException.class,()->r.read(0,51));assertThrows(IllegalArgumentException.class,()->r.forShipment(null,0,10));assertThrows(IllegalArgumentException.class,()->r.find(new UUID(0,0)));verifyNoInteractions(unused);
    }
    @Test void originalReadonlyProjectionReloadDoesNotWriteOrChangeEventIdentity(){
        var item=sample(UUID.randomUUID(),1,Instant.now());tx.setReadOnly(true);var one=tx.execute(s->reader().read(0,50));var two=tx.execute(s->reader().read(0,50));assertEquals(one,two);assertEquals(item.event(),one.items().getFirst().id());assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt",Integer.class));assertFalse(one.toString().contains(item.parcel().toString()));
        var names=java.util.Arrays.stream(com.elogistic.backend.orders.api.CourierDeliveryCompletions.NativeReservation.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList();
        assertEquals(List.of("podId","expiresAt","receipt"),names);
        var event=one.items().getFirst();var detail=new com.elogistic.backend.orders.api.CourierDeliveryCompletions.Detail(event.assignment(),event.binding(),2,com.elogistic.backend.orders.api.TerminalDeliveryFacts.State.DELIVERED,item.evidence(),event.occurredAt());
        var wire=com.elogistic.backend.orders.api.CourierDeliveryCompletions.NativeDetail.from(detail);assertEquals(item.parcel(),wire.parcelId());assertEquals(2,wire.completionVersion());assertEquals(item.evidence(),wire.acceptedPodId());
    }
    @Test void terminalReaderDecodesRecordedEventAndNeverInitializesMissingBindings(){
        var item=sample(UUID.randomUUID(),1,Instant.parse("2026-12-06T00:00:00Z"));var binding=new com.elogistic.backend.orders.api.StationParcelReads.Binding(item.parcel(),item.shipment());
        var access=new com.elogistic.backend.orders.api.StationParcelReads.Access(){public void requireCurrent(Object resource){assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(ds),resource);}public void requireHeld(com.elogistic.backend.orders.api.StationParcelReads.Binding exact){assertEquals(binding,exact);}};
        var r=new JdbcTerminalDeliveryFacts(ds,"TEST",()->true);var result=tx.execute(s->r.read(access,List.of(binding),v->v.result()));assertInstanceOf(com.elogistic.backend.orders.api.TerminalDeliveryFacts.Available.class,result);
        var fact=((com.elogistic.backend.orders.api.TerminalDeliveryFacts.Available)result).snapshot().items().getFirst();assertEquals(com.elogistic.backend.orders.api.TerminalDeliveryFacts.State.DELIVERED,fact.state());assertEquals(item.attempt(),fact.attemptId());assertEquals(item.event(),fact.eventId());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision",Integer.class));
    }
    @Test void legacyNoneAndEmptyAttestationDoNotRequireCompletionStorage(){
        var legacy=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=PostgreSQL;DB_CLOSE_DELAY=-1","sa","");var sql=new JdbcTemplate(legacy);sql.execute("CREATE SCHEMA orders");decoderLockSyntax(sql);
        sql.execute("CREATE TABLE orders.terminal_delivery_source(reference UUID,revision BIGINT,environment TEXT,schema_version TEXT,policy_reference TEXT,policy_version TEXT)");sql.update("INSERT INTO orders.terminal_delivery_source VALUES(?,1,'TEST','TERMINAL_DELIVERY_SOURCE_1','M4-CURRENT-DELIVERY-FACTS-20261206','1')",catalog);
        sql.execute("CREATE TABLE orders.terminal_delivery_revision(parcel_id UUID,shipment_id UUID,revision BIGINT,source_reference UUID,observation TEXT,booking_operation_key UUID)");UUID parcel=UUID.randomUUID(),shipment=UUID.randomUUID();sql.update("INSERT INTO orders.terminal_delivery_revision VALUES(?,?,1,?,'NONE',?)",parcel,shipment,catalog,UUID.randomUUID());var binding=new com.elogistic.backend.orders.api.StationParcelReads.Binding(parcel,shipment);
        var access=new com.elogistic.backend.orders.api.StationParcelReads.Access(){public void requireCurrent(Object resource){assertSame(org.springframework.transaction.support.TransactionSynchronizationManager.getResource(legacy),resource);}public void requireHeld(com.elogistic.backend.orders.api.StationParcelReads.Binding exact){assertEquals(binding,exact);}};
        var t=new TransactionTemplate(new DataSourceTransactionManager(legacy));t.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);var r=new JdbcTerminalDeliveryFacts(legacy,"TEST",()->true);
        assertInstanceOf(com.elogistic.backend.orders.api.TerminalDeliveryFacts.Available.class,t.execute(s->r.read(access,List.of(binding),v->v.result())));assertInstanceOf(com.elogistic.backend.orders.api.TerminalDeliveryFacts.Available.class,t.execute(s->r.read(access,List.of(),v->v.result())));
        sql.update("DELETE FROM orders.terminal_delivery_revision");assertInstanceOf(com.elogistic.backend.orders.api.TerminalDeliveryFacts.Unavailable.class,t.execute(s->r.read(access,List.of(binding),v->v.result())));assertEquals(0,sql.queryForObject("SELECT count(*) FROM orders.terminal_delivery_revision",Integer.class));
    }

}
