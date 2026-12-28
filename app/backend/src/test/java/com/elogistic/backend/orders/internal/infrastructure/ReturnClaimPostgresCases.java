package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Independent of OPS driver 1279. No action or decision rows are inserted by these checks. */
public final class ReturnClaimPostgresCases {
    private ReturnClaimPostgresCases() {}

    /** Existing isolated Orders storage only; do not activate the cancellation or target locations. */
    public static void migrate(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database db) {
        var base=db.flyway("latest");
        var schema=org.flywaydb.core.Flyway.configure().configuration(base.getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration",
                        "classpath:return-action-migration","classpath:return-decision-migration")
                .target("95.19").load();
        schema.migrate();schema.validate();
        assertEquals("95.19",schema.info().current().getVersion().getVersion());
        assertEquals(0,schema.migrate().migrationsExecuted);
    }

    public static void requireFresh(DataSource source,JdbcBusinessReturnEligibility guard,UUID shipment,UUID requester) {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.executeWithoutResult(status->guard.guard((ConnectionHolder)TransactionSynchronizationManager.getResource(source),shipment,requester));
    }

    // Synthetic review input only. No approval, receipt, handover or custody change.
    public static void verifyPersonal(DataSource source,ReturnHandoverReads.RequesterAccess access,long boundary) {
        var sql=new JdbcTemplate(source);
        var current=new java.util.concurrent.atomic.AtomicBoolean(true);
        record Booking(String database,UUID owner,UUID shipment,UUID key) {}
        var booking=sql.queryForObject("""
                SELECT current_database(),owner_id,shipment_id,operation_key FROM orders.pilot_booking_receipt
                """,(r,n)->new Booking(r.getString(1),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getObject(4,UUID.class)));
        var shipment=booking.shipment();
        var owner=booking.owner();
        var parcels=sql.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=?",UUID.class,shipment);
        var review=new JdbcBusinessReturnEligibility.PersonalReview(booking.database(),boundary,owner,shipment,
                booking.key(),Set.copyOf(parcels),UUID.randomUUID(),"b".repeat(64));
        var guard=new JdbcBusinessReturnEligibility(source,access,review,current::get);
        requireFresh(source,guard,shipment,owner);
        assertThrows(IllegalStateException.class,()->requireFresh(source,guard,shipment,UUID.randomUUID()));
        var changed=new JdbcBusinessReturnEligibility.PersonalReview(review.database(),boundary,owner,shipment,
                review.booking(),Set.of(parcels.getFirst(),UUID.randomUUID()),review.reviewer(),review.evidenceSha256());
        var wrongPair=new JdbcBusinessReturnEligibility(source,access,changed,current::get);
        assertThrows(IllegalStateException.class,()->requireFresh(source,wrongPair,shipment,owner));

        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        lostCoverageRollsBack(tx,()->guard.guard((ConnectionHolder)TransactionSynchronizationManager.getResource(source),
                shipment,owner),current);
        assertThrows(IllegalStateException.class,()->requireFresh(source,guard,shipment,owner));
    }

    public static void verify(DataSource source,JdbcBusinessReturnEligibility guard,
            JdbcBusinessReturnEligibility foreign,UUID shipment,UUID requester,
            java.util.concurrent.atomic.AtomicBoolean coverage,Callable<Boolean> revoke,
            Callable<Boolean> restore,Callable<Integer> claim,Callable<Integer> closeClaim) throws Exception {
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        missingApproval(source,guard,tx);
        Runnable verify=()->guard.guard((ConnectionHolder)TransactionSynchronizationManager.getResource(source),
                shipment,requester);
        tx.executeWithoutResult(s->verify.run());
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->foreign.guard(
                (ConnectionHolder)TransactionSynchronizationManager.getResource(source),shipment,requester)));
        lostCoverageRollsBack(tx,verify,coverage);
        coverage.set(true);
        assertTrue(contend(source,tx,verify,revoke));
        assertThrows(RuntimeException.class,()->tx.executeWithoutResult(s->verify.run()));
        assertTrue(restore.call());
        tx.executeWithoutResult(s->verify.run());
        assertEquals(201,contend(source,tx,verify,claim));
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->verify.run()));
        assertEquals(200,closeClaim.call());
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->verify.run()));
    }

    private static void lostCoverageRollsBack(TransactionTemplate tx,Runnable verify,
            java.util.concurrent.atomic.AtomicBoolean coverage) {
        var completion=new java.util.concurrent.atomic.AtomicInteger(-1);
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->{
            verify.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { completion.set(status); }
            });
            coverage.set(false);
        }));
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK,completion.get());
        assertFalse(coverage.get());
    }

    private static void missingApproval(DataSource source,JdbcBusinessReturnEligibility guard,TransactionTemplate tx) {
        var enabled=new java.util.concurrent.atomic.AtomicBoolean(true);
        JdbcBusinessReturnHandoverReads.VerifiedRecipient recipient=(resource,ref)->fail("No recipient before approval");
        var ref=new Revision(UUID.randomUUID(),2);
        var shipment=UUID.randomUUID();
        var pair=List.of(UUID.randomUUID(),UUID.randomUUID());
        assertThrows(IllegalStateException.class,()->guard.requireApproved(new Object(),ref,shipment,pair));
        assertThrows(IllegalStateException.class,()->guard.approved(new Object(),ref,shipment));
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->tx.executeWithoutResult(s->{
            assertThrows(IllegalStateException.class,()->guard.requireApproved(
                    TransactionSynchronizationManager.getResource(source),ref,shipment,null));
            assertTrue(s.isRollbackOnly());
        }));
        assertThrows(IllegalStateException.class,()->tx.execute(s->guard.approved(
                TransactionSynchronizationManager.getResource(source),ref,shipment)));
        record Invalid(Revision action,List<UUID> parcels,boolean foreignResource) {}
        for (var invalid:List.of(new Invalid(new Revision(ref.id(),1),pair,false),
                new Invalid(new Revision(ref.id(),3),pair,false),
                new Invalid(ref,List.of(pair.getFirst()),false),
                new Invalid(ref,List.of(pair.getFirst(),pair.getFirst()),false),
                new Invalid(ref,pair,true),new Invalid(ref,pair,false))) {
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->
                    tx.executeWithoutResult(s->{
                        var current=TransactionSynchronizationManager.getResource(source);
                        assertThrows(IllegalStateException.class,()->guard.requireApproved(
                                invalid.foreignResource() ? new Object() : current,
                                invalid.action(),shipment,invalid.parcels()));
                        assertTrue(s.isRollbackOnly());
                    }));
        }
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->tx.executeWithoutResult(s->{
            var foreignHolder=new ConnectionHolder(org.mockito.Mockito.mock(java.sql.Connection.class));
            assertThrows(IllegalStateException.class,()->guard.requireApproved(foreignHolder,ref,shipment,pair));
            assertTrue(s.isRollbackOnly());
            assertFalse(foreignHolder.isRollbackOnly(),"Never mark a foreign transaction instead of the owning one");
        }));
        var access=new ReturnHandoverReads.Access() {
            public void requireCurrent(Object resource,Revision requested) {
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(ref,requested);
            }
            public void requireHandover(Object resource,ReturnHandoverReads.Current current) {
                fail("No mandate lookup without a decision");
            }
        };
        assertThrows(IllegalStateException.class,()->new JdbcBusinessReturnHandoverReads(source,"LOCAL",enabled::get,guard,recipient));
        var reader=new JdbcBusinessReturnHandoverReads(source,"TEST",enabled::get,guard,recipient);
        Runnable read=()->reader.read(access,ref,view->fail("No Current from an empty result"));
        assertThrows(IllegalStateException.class,read::run);
        for (long version:java.util.List.of(1L,3L))
            assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->
                    reader.read(access,new Revision(ref.id(),version),v->fail())));
        for (boolean active:java.util.List.of(false,true)) {
            enabled.set(active);
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,()->
                    tx.executeWithoutResult(s->{
                        var failure=assertThrows(IllegalStateException.class,read::run);
                        assertEquals("RETURN_HANDOVER_UNAVAILABLE",failure.getMessage());
                        assertTrue(s.isRollbackOnly());
                    }));
        }
    }

    private static <T> T contend(DataSource source,TransactionTemplate tx,Runnable verify,Callable<T> writer)
            throws Exception {
        var sql=new JdbcTemplate(source);
        try (var worker=Executors.newSingleThreadExecutor()) {
            var future=tx.execute(status->{
                verify.run();
                var pending=worker.submit(writer);
                var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                do {
                    assertFalse(pending.isDone(),"writer did not serialize against eligibility");
                    if (Boolean.TRUE.equals(sql.queryForObject("""
                            SELECT EXISTS (SELECT FROM pg_locks other WHERE NOT granted
                               AND pg_backend_pid()=ANY(pg_blocking_pids(other.pid)))
                            """,Boolean.class))) return pending;
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(15));
                } while(System.nanoTime()<deadline);
                throw new AssertionError("writer not observed waiting on current backend");
            });
            return future.get(10,TimeUnit.SECONDS);
        }
    }
}
