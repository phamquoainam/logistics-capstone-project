package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Fixture issuer and V91 receipt projection. Only V96 persistence is under test. */
public final class RemittancePostingPostgresCases {
    private RemittancePostingPostgresCases() {}

    public static void verify(DataSource source, UUID courier, UUID station, UUID x, UUID y, String open) {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var jdbc = new JdbcTemplate(source);
        var cashier = randomUUID();
        var shift = randomUUID();
        var desk = randomUUID();
        var key = randomUUID();
        var countKey = randomUUID();
        var denied = new AtomicBoolean();
        var readOnly = new AtomicBoolean();
        assertEquals(1, jdbc.update(open, shift, station, cashier, desk));
        var records = Map.of(x, read(jdbc, x, courier), y, read(jdbc, y, courier));
        JdbcRemittancePostings.CollectionProof issued = (resource, owner, id) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals(courier, owner);
            return records.get(id);
        };
        RemittanceAccess grants = (resource, audience, actor, site, permission) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            var expected = audience == RemittanceAccess.Audience.COURIER ? courier : cashier;
            if (!expected.equals(actor) || !site.equals(station) || denied.get()) throw new SecurityException();
            if (readOnly.get() && switch (permission) {
                case COD_REMITTANCE_SUBMIT, COD_CASHIER_COUNT, COD_CASHIER_CLOSE -> true;
                default -> false;
            }) throw new SecurityException();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean read) {
                    if (denied.get()) throw new SecurityException();
                }
            });
        };
        var writes = new JdbcRemittancePostings(source, "TEST", "SIMULATED_VND_1");
        var selection = new Selection(courier, station, shift, 1, desk, 1,
                List.of(new Due(x, 4, 100001), new Due(y, 4, 125000)));
        var amounts = List.of(new Declaration(x, 100001), new Declaration(y, 125000));
        assertThrows(IllegalStateException.class, () -> writes.submit(grants, issued, courier, key, selection, amounts));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.submit(grants, (resource, actor, id) -> records.get(x), courier, key, selection, amounts)));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(writes.submit(grants, issued, courier, key, selection, amounts));
            denied.set(true);
        }));
        denied.set(false);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_remittance_request WHERE shift_id=?",
                Integer.class, shift));
        var request = raceSameKey(tx, grants, RemittanceAccess.Permission.COD_REMITTANCE_SUBMIT,
                issuer -> writes.submit(issuer, issued, courier, key, selection, amounts));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_remittance_request WHERE shift_id=?",
                Integer.class, shift));
        assertNotNull(request);
        readOnly.set(true);
        assertEquals(request, tx.execute(s -> writes.submit(grants, issued, courier, key, selection, amounts.reversed())));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                writes.submit(grants, issued, courier, key, selection,
                        List.of(new Declaration(x, 100000), new Declaration(y, 125001)))));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.submit(grants, issued, courier, randomUUID(), selection, amounts)));
        readOnly.set(false);
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.submit(grants, issued, courier, randomUUID(), selection, amounts)));

        var shortLine = new Observed(x, 91001, List.of(new NoteCount(1, 1), new NoteCount(1000, 1),
                new NoteCount(20000, 2), new NoteCount(50000, 1)));
        var excess = new Observed(y, 134000, List.of(new NoteCount(2000, 2), new NoteCount(10000, 1),
                new NoteCount(20000, 1), new NoteCount(100000, 1)));
        var counted = List.of(shortLine, excess);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, issued, courier, station, request, countKey, counted)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, issued, cashier, randomUUID(), request, countKey, counted)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                writes.count(grants, issued, cashier, station, request, countKey, List.of(shortLine))));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(writes.count(grants, issued, cashier, station, request, countKey, counted));
            denied.set(true);
        }));
        denied.set(false);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        var receipt = raceSameKey(tx, grants, RemittanceAccess.Permission.COD_CASHIER_COUNT,
                issuer -> writes.count(issuer, issued, cashier, station, request, countKey, counted));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        assertNotNull(receipt);
        readOnly.set(true);
        assertEquals(receipt, tx.execute(s ->
                writes.count(grants, issued, cashier, station, request, countKey, counted.reversed())));
        var differentNotes = new Observed(y, 134000, List.of(new NoteCount(1000, 134)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                writes.count(grants, issued, cashier, station, request, countKey, List.of(shortLine, differentNotes))));
        denied.set(true);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, issued, cashier, station, request, countKey, counted)));
        denied.set(false);
        readOnly.set(false);
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.count(grants, issued, cashier, station, request, randomUUID(), counted)));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(DISTINCT discrepancy_id) FROM finance.cod_count_item WHERE request_id=? AND
                    ((collection_id=? AND accepted_vnd=91001 AND outstanding_vnd=9000 AND excess_vnd=0)
                    OR (collection_id=? AND accepted_vnd=125000 AND outstanding_vnd=0 AND excess_vnd=9000))
                """, Integer.class, request, x, y));
    }

    // The first transaction cannot commit until the other has missed the original key
    // and reached its write check. Neither thread shares its transaction or callback.
    private static UUID raceSameKey(TransactionTemplate tx, RemittanceAccess grants,
                                    RemittanceAccess.Permission write, Function<RemittanceAccess, UUID> command) {
        var posted = new CountDownLatch(1);
        var admitted = new CountDownLatch(1);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var concurrent = worker.submit(() -> {
                await(posted);
                return tx.execute(s -> command.apply((resource, audience, actor, station, permission) -> {
                    grants.requireGrant(resource, audience, actor, station, permission);
                    if (permission == write) admitted.countDown();
                }));
            });
            var primary = tx.execute(s -> {
                var id = command.apply(grants);
                posted.countDown();
                await(admitted);
                return id;
            });
            assertEquals(primary, concurrent.get(10, TimeUnit.SECONDS));
            return primary;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new AssertionError(e);
        }
    }

    private static void await(CountDownLatch ready) {
        try {
            assertTrue(ready.await(8, TimeUnit.SECONDS), "Concurrent remittance did not reach its admission check");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static Recorded read(JdbcTemplate jdbc, UUID id, UUID courier) {
        return jdbc.queryForObject("""
                SELECT obligation_id, attempt_id, original_key, received_vnd, collected_at
                FROM finance.cod_collection WHERE id=? AND courier_id=? AND environment='TEST'
                """, (rs, n) -> {
            var shipment = randomUUID();
            var assignment = new Reference(randomUUID(), 4);
            var attempt = new Reference(rs.getObject(2, UUID.class), 1);
            var parcel = new ReleasedParcel(randomUUID(), randomUUID(), 2);
            var money = new Money(rs.getLong(4), "VND");
            var terms = new Terms(new Reference(rs.getObject(1, UUID.class), 1), shipment, money,
                    "BUSINESS_COD_CASH_V1", List.of(parcel.parcelId()));
            var delivery = new Delivery(shipment, assignment, randomUUID(), courier, List.of(parcel));
            var pods = new Evidence(attempt,
                    List.of(new ParcelPod(parcel.parcelId(), randomUUID(), attempt, assignment, courier)));
            var original = new Confirmation(rs.getObject(3, UUID.class), terms, delivery,
                    new CashAcknowledgement(money, true), pods);
            return new Recorded(id, original, rs.getTimestamp(5).toInstant());
        }, id, courier);
    }
}
