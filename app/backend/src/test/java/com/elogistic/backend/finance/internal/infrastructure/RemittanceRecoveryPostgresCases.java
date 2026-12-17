package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

public final class RemittanceRecoveryPostgresCases {
    private RemittanceRecoveryPostgresCases() {}

    /** Test issuer only. A successful historical lookup is not an authorization to post again. */
    public static void verify(DataSource source, UUID request, UUID key, UUID courier, UUID station,
                              UUID shift, UUID desk, UUID a, UUID b,
                              UUID cashier, UUID countKey, UUID receipt) {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setReadOnly(true);
        var store = new JdbcRemittanceRequests(source, "TEST");
        var lines = List.of(new Due(a, 4, 100001), new Due(b, 4, 125000));
        var preview = new Selection(courier, station, shift, 1, desk, 1, lines);
        var declared = List.of(new Declaration(b, 125000), new Declaration(a, 100001));
        var allowed = new AtomicBoolean(true);
        JdbcRemittanceRequests.ReceiptAccess access = (resource, actor, site) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            if (!courier.equals(actor) || !station.equals(site) || !allowed.get()) throw new SecurityException();
        };
        assertThrows(IllegalStateException.class, () -> store.recover(access, key, preview, declared));
        assertThrows(IllegalStateException.class, () -> new JdbcRemittanceRequests(source, "PRODUCTION"));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                store.recover(access, randomUUID(), preview, declared)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                new JdbcRemittanceRequests(source, "LOCAL").recover(access, key, preview, declared)));
        for (var foreign : List.of(new Selection(randomUUID(), station, shift, 1, desk, 1, lines),
                                   new Selection(courier, randomUUID(), shift, 1, desk, 1, lines))) {
            assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover(access, key, foreign, declared)));
            // Even if the actor has access to another site, the original lookup remains site and actor bound.
            assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recover(
                    (resource, actor, site) -> assertSame(resource, TransactionSynchronizationManager.getResource(source)),
                    key, foreign, declared)));
        }
        for (var stale : List.of(new Selection(courier, station, shift, 2, desk, 1, lines),
                                 new Selection(courier, station, shift, 1, desk, 2, lines),
                                 new Selection(courier, station, shift, 1, randomUUID(), 1, lines),
                                 new Selection(courier, station, shift, 1, desk, 1, List.of(lines.getFirst())),
                                 new Selection(courier, station, shift, 1, desk, 1,
                                         List.of(new Due(a, 5, 100001), lines.getLast())))) {
            assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                    store.recover(access, key, stale, declared)));
        }
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recover(access, key, preview,
                List.of(new Declaration(a, 125000), new Declaration(b, 100001)))));
        var checked = new AtomicBoolean();
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover((resource, actor, site) -> {
            access.requireCurrent(resource, actor, site);
            if (checked.getAndSet(true)) throw new SecurityException("revoked during read");
        }, key, preview, declared)));
        assertTrue(checked.get());
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!allowed.get()) throw new SecurityException("revoked");
                }
            });
            assertEquals(request, store.recover(access, key, preview, declared));
            allowed.set(false);
        }));
        assertFalse(allowed.get());
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recover(access, key, preview, declared)));
        allowed.set(true);
        assertEquals(request, tx.execute(s -> store.recover(access, key, preview, declared.reversed())));
        String policy = "SIMULATED_VND_1";
        JdbcRemittanceRequests.CountAccess countAccess = (resource, actor, original, selection) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            if (!allowed.get() || !actor.equals(cashier) || !original.equals(request)
                    || !selection.stationId().equals(station)) throw new SecurityException();
        };
        var first = new Observed(a, 91001, List.of(new NoteCount(1, 1), new NoteCount(1000, 1),
                new NoteCount(20000, 2), new NoteCount(50000, 1)));
        var second = new Observed(b, 134000, List.of(new NoteCount(2000, 2), new NoteCount(10000, 1),
                new NoteCount(20000, 1), new NoteCount(100000, 1)));
        var counts = List.of(first, second);
        assertEquals(receipt, tx.execute(s -> store.recoverCount(countAccess, cashier, countKey,
                request, preview, policy, counts.reversed())));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                key, request, preview, policy, counts)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, preview, "SIMULATED_VND_2", counts)));
        var replaced = new Selection(courier, station, shift, 1, desk, 2, lines);
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, replaced, policy, counts)));
        var differentNotes = new Observed(a, 91001, List.of(new NoteCount(1, 1), new NoteCount(1000, 91)));
        for (var mismatch : List.of(List.of(first), List.of(first, first), List.of(differentNotes, second))) {
            assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                    countKey, request, preview, policy, mismatch)));
        }
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recoverCount(countAccess, randomUUID(),
                countKey, request, preview, policy, counts)));
        allowed.set(false);
        assertThrows(SecurityException.class, () -> tx.execute(s -> store.recoverCount(countAccess, cashier,
                countKey, request, preview, policy, counts)));
    }
}
