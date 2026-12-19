package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations.Command;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPreIntakeCancellations.Receipt;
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

    private void exercise(UUID historical, UUID fresh, UUID late) throws Exception {
        var cancel=command(fresh);
        var accepted=command(late);
        assertThrows(IllegalStateException.class,()->intakeCheck(command(historical)));
        intakeCheck(cancel);
        assertThrows(IllegalStateException.class,()->cancel(
                new Command(fresh,List.of(cancel.parcels().getFirst()),UUID.randomUUID()),()->{}));
        assertThrows(IllegalStateException.class,()->intakeCheck(new Command(fresh,accepted.parcels(),UUID.randomUUID())));
        assertThrows(IllegalStateException.class,()->new Command(fresh,
                List.of(cancel.parcels().getFirst(),cancel.parcels().getFirst()),UUID.randomUUID()));
        var rejected=assertThrows(org.springframework.dao.DataAccessException.class,()->cancel(accepted,()->{}));
        assertTrue(rejected.getMostSpecificCause().getMessage().contains("CANCEL_NOT_ELIGIBLE"));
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
}
