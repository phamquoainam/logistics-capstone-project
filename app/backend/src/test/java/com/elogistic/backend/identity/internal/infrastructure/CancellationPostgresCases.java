package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces;
import com.elogistic.backend.workflow.internal.CustomerShipmentActionAdmission;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations;
import com.elogistic.backend.orders.api.CustomerCancellations.Command;
import com.elogistic.backend.orders.api.CustomerCancellations.Ineligible;
import com.elogistic.backend.orders.api.CustomerCancellations.Receipt;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated PG only. The caller provides a real verified session, scoped access
 * verifier and distinct committed Bookings, including one actually accepted. */
final class CancellationPostgresCases {
    private final JdbcTemplate jdbc;
    private final DataSource source;
    private final CustomerAdmission admission;
    private final JdbcPreIntakeCancellations writer;
    private final AtomicBoolean enabled=new AtomicBoolean(true);

    private CancellationPostgresCases(DataSource source, CustomerAdmission admission) {
        this.source=source;
        jdbc=new JdbcTemplate(source);
        this.admission=admission;
        writer=new JdbcPreIntakeCancellations(source,"TEST",enabled::get);
    }

    static void verify(DataSource source, CustomerAdmission admission, UUID historical, UUID fresh, UUID late)
            throws Exception {
        new CancellationPostgresCases(source,admission).exercise(historical,fresh,late);
    }

    interface BusinessHttp { void check(Command command, boolean revoked) throws Exception; }

    static void verifyBusiness(DataSource source, CustomerAdmission admission, UUID org, UUID site,
                               UUID wrongSite, UUID shipment, Callable<Boolean> revoke, BusinessHttp http) throws Exception {
        var check=new CancellationPostgresCases(source,admission);
        var actions=new CustomerShipmentActionAdmission(source,admission,new JdbcBusinessWorkspaces(source,true,"TEST"));
        var command=check.command(shipment);
        var original=new Command(shipment,command.parcels().reversed(),command.originalKey());
        var writer=check.writer;
        assertTrue(actions.execute(session(),org,site,shipment,
                (proof,activity)->writer.receipt(proof,original)).isEmpty());
        check.intakeCheck(command);
        // The same owner is entitled at both facilities. Only the original Booking site is valid.
        assertEquals("CANCEL_SOURCE_UNAVAILABLE",assertThrows(IllegalStateException.class,()->
                actions.execute(session(),org,wrongSite,shipment,
                        (proof,activity)->writer.cancel(proof,command))).getMessage());
        assertThrows(IllegalStateException.class,()->actions.execute(session(),null,null,shipment,
                (proof,activity)->writer.cancel(proof,command)));
        check.intakeCheck(command);
        http.check(original,false);
        var saved=actions.execute(session(),org,site,shipment,
                (proof,activity)->writer.receipt(proof,original)).orElseThrow();
        assertEquals(saved,actions.execute(session(),org,site,shipment,
                (proof,activity)->writer.cancel(proof,command)));
        assertThrows(IllegalStateException.class,()->actions.execute(session(),org,wrongSite,shipment,
                (proof,activity)->writer.receipt(proof,original)));
        assertTrue(revoke.call());
        http.check(original,true);
        assertThrows(SecurityException.class,()->actions.execute(session(),org,site,shipment,
                (proof,activity)->writer.receipt(proof,original)));
        assertThrows(SecurityException.class,()->actions.execute(session(),org,site,shipment,
                (proof,activity)->writer.cancel(proof,original)));
        assertEquals("SHIPMENT_CANCELLED",assertThrows(IllegalStateException.class,()->check.intakeCheck(command)).getMessage());
        assertEquals(1,check.jdbc.queryForObject("""
                SELECT count(*) FROM orders.shipment_action_revision
                WHERE shipment_id=? AND decision='CANCELLED'
                """,Integer.class,shipment));
        assertEquals(0,check.jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",
                Integer.class,shipment));
    }

    static void verifyDisputed(DataSource source, CustomerAdmission admission, UUID org, UUID site, UUID shipment) {
        var check=new CancellationPostgresCases(source,admission);
        var actions=new CustomerShipmentActionAdmission(source,admission,new JdbcBusinessWorkspaces(source,true,"TEST"));
        var command=check.command(shipment);
        var rejected=assertThrows(Ineligible.class,()->
                actions.execute(session(),org,site,shipment,(proof,activity)->check.writer.cancel(proof,command)));
        requireRejectedByDatabase(rejected);
        assertTrue(actions.execute(session(),org,site,shipment,
                (proof,activity)->check.writer.receipt(proof,command)).isEmpty());
        assertEquals(0,check.jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE shipment_id=?",
                Integer.class,shipment));
    }

    private static void requireRejectedByDatabase(Ineligible failure) {
        var error=assertInstanceOf(org.springframework.dao.DataAccessException.class,failure.getCause());
        var sql=assertInstanceOf(java.sql.SQLException.class,error.getMostSpecificCause());
        assertEquals("23514",sql.getSQLState());
        assertTrue(sql.getMessage().contains("CANCEL_NOT_ELIGIBLE"));
    }

    private static CustomerRequestContext.Request session() {
        return new CustomerRequestContext.Request(UUID.randomUUID(),"synthetic-verified-claim");
    }

    private Command command(UUID id) {
        var parcels=jdbc.queryForList("SELECT id FROM orders.pilot_parcel WHERE shipment_id=? ORDER BY id",UUID.class,id);
        assertEquals(2,parcels.size());
        return new Command(id,parcels,UUID.randomUUID());
    }

    private Receipt cancel(Command command, Runnable after) {
        return admission.execute("synthetic-verified-claim",UUID.randomUUID(),Set.of(),ctx->{
            var result=writer.cancel((resource,shipment)->{
                admission.requireCurrent(ctx);
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(command.shipment(),shipment);
                return new CustomerReturnRequests.Requester(ctx.actor().accountId(),ctx.sessionId(),null,null);
            },command);
            after.run();
            return result;
        });
    }

    private void intakeCheck(Command command) {
        admission.execute("synthetic-verified-claim",UUID.randomUUID(),Set.of(),ctx->{
            writer.requireNotCancelled(TransactionSynchronizationManager.getResource(source),
                    command.shipment(),command.parcels());
            return null;
        });
    }

    static void verifyIntakeWins(DataSource source, CustomerAdmission admission, UUID shipment,
                                 Callable<Integer> accept) throws Exception {
        var check=new CancellationPostgresCases(source,admission);
        var request=check.command(shipment);
        // Station holds the Identity lock while waiting for Intake. Cancellation queues behind Station.
        try (var pool=Executors.newFixedThreadPool(2); var gate=source.getConnection();
             var statement=gate.createStatement()) {
            gate.setAutoCommit(false);
            Future<Integer> intake;
            Future<Receipt> cancellation;
            try {
                statement.execute("SELECT pg_advisory_xact_lock(730021,1)");
                intake=pool.submit(accept);
                awaitBlockedWriter(statement,false);
                cancellation=pool.submit(()->check.cancel(request,()->fail("late cancellation staged")));
                awaitBlockedWriter(statement,true);
            } finally {
                gate.rollback();
            }
            assertEquals(200,intake.get(10,TimeUnit.SECONDS));
            var rejected=assertThrows(ExecutionException.class,()->cancellation.get(10,TimeUnit.SECONDS));
            requireRejectedByDatabase(assertInstanceOf(Ineligible.class,rejected.getCause()));
        }
        assertEquals(1,check.jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",Integer.class,shipment));
        assertEquals(request.parcels(),check.jdbc.queryForList(
                "SELECT parcel_id FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id",UUID.class,shipment));
        assertEquals(0,check.jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE shipment_id=?",Integer.class,shipment));
    }

    static com.elogistic.backend.dispatch.api.StationIntake station(DataSource source, java.time.Clock clock) {
        var orders=new JdbcPreIntakeCancellations(source,"TEST",()->true);
        return new com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake(
                source,clock,true,"TEST",null,null,false,(shipment,parcels)->
                    orders.requireNotCancelled(TransactionSynchronizationManager.getResource(source),shipment,parcels));
    }

    private static void denied(org.springframework.mock.web.MockHttpServletResponse response) throws Exception {
        assertEquals(409,response.getStatus());
        assertEquals("INTAKE_POLICY_BLOCKED",new tools.jackson.databind.ObjectMapper()
                .readTree(response.getContentAsString()).get("code").asString());
        assertEquals("no-store",response.getHeader("Cache-Control"));
    }

    static void verifyCancellationWins(DataSource source, CustomerAdmission admission, UUID shipment,
              Callable<org.springframework.mock.web.MockHttpServletResponse> accept,
              Callable<org.springframework.mock.web.MockHttpServletResponse> scan,
              Callable<org.springframework.mock.web.MockHttpServletResponse> replay, String original) throws Exception {
        var check=new CancellationPostgresCases(source,admission);
        var request=check.command(shipment);
        var jdbc=check.jdbc;
        var scans=jdbc.queryForList("SELECT id FROM dispatch.pilot_intake_scan WHERE shipment_id=? ORDER BY id",UUID.class,shipment);
        assertEquals(2,scans.size());
        Receipt receipt;
        try (var pool=Executors.newFixedThreadPool(2); var gate=source.getConnection();
             var statement=gate.createStatement()) {
            gate.setAutoCommit(false);
            Future<Receipt> cancellation;
            Future<org.springframework.mock.web.MockHttpServletResponse> intake;
            try {
                statement.execute("SELECT pg_advisory_xact_lock(730021,1)");
                cancellation=pool.submit(()->check.cancel(request,()->{}));
                awaitBlockedWriter(statement,false);
                intake=pool.submit(accept);
                awaitBlockedWriter(statement,true);
            } finally {
                gate.rollback();
            }
            receipt=cancellation.get(10,TimeUnit.SECONDS);
            denied(intake.get(10,TimeUnit.SECONDS));
        }
        denied(scan.call());
        var recovered=replay.call();
        assertEquals(200,recovered.getStatus());
        assertEquals(original,recovered.getContentAsString());
        assertEquals(receipt,check.cancel(request,()->{}));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE shipment_id=? AND decision='CANCELLED'",Integer.class,shipment));
        assertEquals(request.parcels(),jdbc.queryForList("SELECT parcel_id FROM orders.shipment_action_item WHERE shipment_id=? AND revision_id=? ORDER BY parcel_id",UUID.class,shipment,receipt.id()));
        assertEquals(scans,jdbc.queryForList("SELECT id FROM dispatch.pilot_intake_scan WHERE shipment_id=? ORDER BY id",UUID.class,shipment));
        assertEquals(scans,jdbc.queryForList("SELECT target_id FROM dispatch.pilot_intake_receipt WHERE shipment_id=? ORDER BY target_id",UUID.class,shipment));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",Integer.class,shipment));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,shipment));
    }

    private static void awaitBlockedWriter(java.sql.Statement monitor,boolean secondWriter) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime()<deadline) {
            try (var rows=monitor.executeQuery("""
                    SELECT EXISTS (
                        SELECT FROM pg_locks intake
                        WHERE intake.locktype='advisory' AND NOT intake.granted
                          AND intake.database=(SELECT oid FROM pg_database WHERE datname=current_database())
                          AND intake.classid=730021 AND intake.objid=1 AND intake.objsubid=2
                          AND pg_backend_pid()=ANY(pg_blocking_pids(intake.pid))
                          AND (NOT %s OR EXISTS (
                              SELECT FROM pg_locks customer
                              WHERE customer.locktype='advisory' AND NOT customer.granted
                                AND customer.database=intake.database AND customer.objsubid=1
                                AND customer.classid=x'4944454e'::int AND customer.objid=x'54495459'::int
                                AND intake.pid=ANY(pg_blocking_pids(customer.pid)))))
                    """.formatted(secondWriter))) {
                if(rows.next() && rows.getBoolean(1)) return;
            }
            Thread.sleep(10);
        }
        fail(secondWriter ? "Second writer did not queue at Identity" : "First writer did not reach Intake lock");
    }

    private void caughtDenialMustAbort(Command command) {
        var checked = new AtomicBoolean();
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class, () ->
            admission.execute("synthetic-verified-claim", UUID.randomUUID(), Set.of(), ctx -> {
                var holder = (org.springframework.jdbc.datasource.ConnectionHolder)
                        TransactionSynchronizationManager.getResource(source);
                assertThrows(SecurityException.class, () -> writer.cancel((resource, shipment) -> {
                    admission.requireCurrent(ctx);
                    assertSame(holder, resource);
                    assertEquals(command.shipment(), shipment);
                    // Reject only after both items have been staged, while the underlying session is valid.
                    if (jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_item WHERE shipment_id=?",
                            Integer.class, shipment) == 2) {
                        checked.set(true);
                        throw new SecurityException("ACTION_SCOPE_LOST");
                    }
                    return new CustomerReturnRequests.Requester(ctx.actor().accountId(),ctx.sessionId(),null,null);
                },command));
                assertTrue(checked.get());
                assertTrue(holder.isRollbackOnly(), "caught authorization loss must abort the physical transaction");
                return null;
            }));
        assertTrue(checked.get());
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision WHERE shipment_id=?",
                Integer.class,command.shipment()));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_item WHERE shipment_id=?",
                Integer.class,command.shipment()));
    }

    private void exercise(UUID historical, UUID fresh, UUID late) throws Exception {
        var cancel=command(fresh);
        var accepted=command(late);
        assertTrue(status(fresh).isEmpty());
        assertTrue(status(historical).isEmpty());
        assertThrows(Ineligible.class,()->cancel(command(historical),()->fail("historical cancellation staged")));
        enabled.set(false);
        try { assertThrows(IllegalStateException.class,()->status(fresh)); }
        finally { enabled.set(true); }
        intakeCheck(command(historical));
        intakeCheck(cancel);
        assertThrows(IllegalStateException.class,()->cancel(
                new Command(fresh,List.of(cancel.parcels().getFirst()),UUID.randomUUID()),()->{}));
        assertThrows(IllegalStateException.class,()->intakeCheck(new Command(fresh,accepted.parcels(),UUID.randomUUID())));
        assertThrows(IllegalStateException.class,()->new Command(fresh,
                List.of(cancel.parcels().getFirst(),cancel.parcels().getFirst()),UUID.randomUUID()));
        requireRejectedByDatabase(assertThrows(Ineligible.class,()->cancel(accepted,()->{})));
        caughtDenialMustAbort(cancel);
        var staged=new AtomicBoolean();
        assertThrows(IllegalStateException.class,()->cancel(cancel,()->{
            staged.set(true);
            enabled.set(false);
        }));
        assertTrue(staged.get());
        enabled.set(true);
        // Remove the request binding after both items were staged. Revalidation
        // must come from the deferred database guard, outside the public callback.
        var lost=assertThrows(RuntimeException.class,()->cancel(cancel,()->{
            assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_item",Integer.class));
            jdbc.queryForObject("SELECT set_config('argopost.cancel_session','',true)",String.class);
        }));
        Throwable cause=lost;
        while (cause.getCause()!=null) cause=cause.getCause();
        var sql=assertInstanceOf(java.sql.SQLException.class,cause);
        assertEquals("42501",sql.getSQLState());
        assertTrue(sql.getMessage().contains("CANCEL_SESSION_REQUIRED"));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision",Integer.class));
        intakeCheck(cancel);
        Receipt committed;
        try (var pool=Executors.newFixedThreadPool(2)) {
            var barrier=new CyclicBarrier(2);
            var lockChecked=new AtomicBoolean();
            Callable<Receipt> competing=()->{
                barrier.await(5,TimeUnit.SECONDS);
                return cancel(cancel,()->{
                    // An independent physical connection cannot take the Intake lock before commit.
                    if (!lockChecked.compareAndSet(false,true)) return;
                    try (var connection=source.getConnection();var statement=connection.createStatement();
                         var result=statement.executeQuery("SELECT pg_try_advisory_xact_lock(730021,1)")) {
                        assertTrue(result.next());
                        assertFalse(result.getBoolean(1));
                    } catch (java.sql.SQLException e) { throw new AssertionError(e); }
                });
            };
            var first=pool.submit(competing);
            var second=pool.submit(competing);
            committed=first.get(15,TimeUnit.SECONDS);
            assertEquals(committed,second.get(15,TimeUnit.SECONDS));
            assertTrue(lockChecked.get());
        }
        assertEquals(committed,cancel(new Command(fresh,cancel.parcels().reversed(),cancel.originalKey()),()->{}));
        var visible=status(fresh).orElseThrow();
        assertEquals(committed.id(),visible.id());
        assertEquals(committed.recordedAt(),visible.recordedAt());
        assertEquals("CANCEL_KEY_CONFLICT",assertThrows(IllegalStateException.class,()->cancel(
                new Command(late,accepted.parcels(),cancel.originalKey()),()->{})).getMessage());
        assertThrows(IllegalStateException.class,()->cancel(command(fresh),()->{}));
        assertEquals("SHIPMENT_CANCELLED",assertThrows(IllegalStateException.class,()->intakeCheck(cancel)).getMessage());
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders.shipment_action_revision",Integer.class));
        assertEquals(cancel.parcels(),jdbc.queryForList("""
                SELECT parcel_id FROM orders.shipment_action_item
                WHERE revision_id=? AND shipment_id=? ORDER BY parcel_id
                """,UUID.class,committed.id(),fresh));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_intake_acceptance WHERE shipment_id=?",Integer.class,late));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",Integer.class,fresh));
    }

    private java.util.Optional<com.elogistic.backend.orders.api.CustomerCancellations.Status> status(UUID shipment) {
        return admission.execute("synthetic-verified-claim",UUID.randomUUID(),Set.of(),ctx->
            writer.status((resource,id,facility)->{
                admission.requireCurrent(ctx);
                assertSame(TransactionSynchronizationManager.getResource(source),resource);
                assertEquals(shipment,id);
                assertNull(facility);
                return new com.elogistic.backend.orders.api.CustomerCancellations.StatusIdentity(
                        ctx.actor().accountId(),ctx.sessionId(),null);
            },shipment));
    }
}
