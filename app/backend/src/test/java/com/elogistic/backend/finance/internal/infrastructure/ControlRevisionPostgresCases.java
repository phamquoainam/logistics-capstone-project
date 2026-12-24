package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodControlRevisions.Command;
import com.elogistic.backend.finance.api.CodControlRevisions.Receipt;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** TEST storage only. The roster and dispute evidence below do not establish genuine R24 authority. */
public final class ControlRevisionPostgresCases {
    private ControlRevisionPostgresCases() {}

    public static void verify(DataSource source, UUID organization) throws Exception {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(java.sql.Connection.TRANSACTION_READ_COMMITTED);
        tx.setTimeout(12);
        var jdbc = new JdbcTemplate(source);
        var actor = randomUUID();
        var duty = randomUUID();
        var party = randomUUID();
        var key = randomUUID();
        var caseId = randomUUID();
        var evidence = randomUUID();
        var until = jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class)
                .toInstant().truncatedTo(ChronoUnit.SECONDS).plusSeconds(90);
        var access = new CodCaseAccess() {
            public Assignment requireCurrent(Object resource, Binding binding) {
                assertSame(resource,TransactionSynchronizationManager.getResource(source));
                return new Assignment(actor,duty,1,binding);
            }
            public void requireDistinct(Object resource, Binding binding, List<UUID> parties) {
                assertSame(resource,TransactionSynchronizationManager.getResource(source));
                assertEquals(List.of(party),parties);
            }
        };
        var reviewer = new java.util.concurrent.atomic.AtomicReference<>(actor);
        var writer = new JdbcControlRevisions(source,"TEST",(holder,command) -> {
            assertSame(holder,TransactionSynchronizationManager.getResource(source));
            return new JdbcControlRevisions.Decision(organization,caseId,1,reviewer.get(),evidence,
                    command.evidenceVersion(),Optional.empty(),0,until,true,true,false,Set.of(party));
        });
        var record = new Command(new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CONTROL_RECORD,
                CodCaseAccess.Operation.CONFIRM,organization,caseId,1,key),evidence,1);
        var lookup = new Command(new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CONTROL_RECORD,
                CodCaseAccess.Operation.RECEIPT,organization,caseId,1,key),evidence,1);
        assertThrows(Unavailable.class, () -> tx.execute(status -> {
            writer.record(access,record);
            return writer.receipt(access,lookup);
        }));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));

        reviewer.set(randomUUID());
        assertThrows(SecurityException.class, () -> tx.execute(status -> writer.record(access,record)));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
        reviewer.set(actor);
        var ready = new CyclicBarrier(2);
        Callable<Receipt> submit = () -> tx.execute(status -> {
            try { ready.await(5,TimeUnit.SECONDS); }
            catch (Exception failure) { throw new AssertionError(failure); }
            return writer.record(access,record);
        });
        Receipt first;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var left = pool.submit(submit);
            var right = pool.submit(submit);
            first = left.get(15,TimeUnit.SECONDS);
            assertEquals(first,right.get(15,TimeUnit.SECONDS));
        }
        assertNotNull(first);
        assertTrue(first.blocked());
        assertEquals(1,first.revision());
        assertEquals(first,tx.execute(status -> writer.receipt(access,lookup)));
        reviewer.set(randomUUID());
        assertThrows(SecurityException.class, () -> tx.execute(status -> writer.receipt(access,lookup)));
        reviewer.set(actor);
        assertThrows(Conflict.class, () -> tx.execute(status -> writer.record(access,
                new Command(record.binding(),evidence,2))));
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM finance.cod_control_revision",Integer.class));
        assertEquals(first.id(),jdbc.queryForObject("""
            SELECT id FROM finance.cod_control_revision WHERE disputed AND held AND NOT restricted
              AND actor_id=? AND organization_id=? AND obligation_id IS NULL AND evidence_id=?
              AND revision=1 AND audit_id IS NOT NULL AND original_key=?
            """,UUID.class,actor,organization,evidence,key));
    }
}
