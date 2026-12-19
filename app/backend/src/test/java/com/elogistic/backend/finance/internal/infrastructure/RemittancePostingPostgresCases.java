package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.CashAcknowledgement;
import com.elogistic.backend.finance.api.CourierCodCollections.Confirmation;
import com.elogistic.backend.finance.api.CourierCodCollections.Delivery;
import com.elogistic.backend.finance.api.CourierCodCollections.Evidence;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.finance.api.CourierCodCollections.ParcelPod;
import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierCodCollections.ReleasedParcel;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.CashierCounts.Command;
import com.elogistic.backend.finance.api.CashierCounts.Note;
import com.elogistic.backend.finance.api.CashierCounts.Observation;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Outstanding;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Counted;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Holder;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Item;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Pending;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

    public static void verify(DataSource source, UUID courier, UUID station, UUID x, UUID y, UUID z, String open) {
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
        var records = Map.of(x, read(jdbc, x, courier), y, read(jdbc, y, courier), z, read(jdbc, z, courier));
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
        // The opening is a distinct test proof, never inferred from the legacy unclosed row.
        var legacy = new JdbcRemittancePostings(source, "TEST", "SIMULATED_VND_1");
        var active = new AtomicBoolean(true);
        var audit = randomUUID();
        var manager = randomUUID();
        var authority = ShiftLifecyclePostgresCases.countProof(source, station, cashier, List.of(manager));
        JdbcRemittanceShifts.OpeningSource openings = (resource, env, locked) -> {
            assertEquals(CashierShift.State.ASSIGNED, locked.state());
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals("TEST", env);
            if (!active.get()) return null;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean read) {
                    if (!active.get()) throw new SecurityException();
                }
            });
            return new JdbcRemittanceShifts.Opening(new Reference(shift, 1), new Reference(desk, 1),
                    station, cashier, locked.start(), audit, List.of(manager));
        };
        var writes = new JdbcRemittancePostings(source, "TEST", "SIMULATED_VND_1", openings);
        var selection = new Selection(courier, station, shift, 1, desk, 1,
                List.of(new Due(x, 4, 100001), new Due(y, 4, 125000)));
        var amounts = List.of(new Declaration(x, 100001), new Declaration(y, 125000));
        var previewTx = new TransactionTemplate(new DataSourceTransactionManager(source));
        previewTx.setReadOnly(true);
        var shiftRef = new Reference(shift, 1);
        var assignmentRef = new Reference(desk, 1);
        assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                legacy.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x))));
        for (int mismatch = 0; mismatch < 6; mismatch++) {
            int change = mismatch;
            var wrong = new JdbcRemittancePostings(source, "TEST", "SIMULATED_VND_1", (resource, env, locked) ->
                    new JdbcRemittanceShifts.Opening(change == 0 ? new Reference(shift, 2) : shiftRef,
                            change == 1 ? new Reference(desk, 2) : assignmentRef, change == 2 ? randomUUID() : station,
                            change == 3 ? randomUUID() : cashier, change == 4 ? locked.end() : locked.start(),
                            change == 5 ? null : audit));
            assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                    wrong.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x))));
        }
        var review = previewTx.execute(s ->
                writes.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(y, x)));
        assertEquals(selection, review.selection());
        previewTx.executeWithoutResult(s -> {
            var empty = new JdbcCashierRemittanceReads(source, "TEST", openings);
            var opened = empty.current(grants, cashier, station);
            assertEquals(new CashierRemittanceReads.Totals(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
                    empty.list(grants, cashier, opened, Optional.empty(), CashierRemittanceReads.Filter.ALL,
                            Optional.empty(), 10).totals());
        });
        assertEquals(new JdbcRemittancePostings.SubmissionAdmission(courier, station, shift, 1, desk, 1,
                true, true), review.admission());
        assertFalse(review.toString().contains(courier.toString()));
        assertThrows(SecurityException.class, () -> previewTx.executeWithoutResult(s -> {
            assertEquals(review, writes.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x, y)));
            active.set(false);
        }));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.submit(grants, issued, courier, key, review.selection(), amounts)));
        active.set(true);
        assertThrows(SecurityException.class, () -> previewTx.executeWithoutResult(s -> {
            assertEquals(review, writes.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x, y)));
            denied.set(true);
        }));
        denied.set(false);
        readOnly.set(true);
        assertThrows(SecurityException.class, () -> previewTx.execute(s ->
                writes.review(grants, issued, courier, station, shiftRef, assignmentRef, List.of(y, x))));
        assertEquals(selection, previewTx.execute(s ->
                writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, List.of(y, x))));
        assertThrows(SecurityException.class, () -> previewTx.execute(s ->
                writes.preview(grants, issued, randomUUID(), station, shiftRef, assignmentRef, List.of(x))));
        assertThrows(SecurityException.class, () -> previewTx.execute(s ->
                writes.preview(grants, issued, courier, randomUUID(), shiftRef, assignmentRef, List.of(x))));
        assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                writes.preview(grants, issued, courier, station, shiftRef, new Reference(desk, 2), List.of(x))));
        for (var ids : List.of(List.<UUID>of(), List.of(x, x), List.of(x, randomUUID())))
            assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                    writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, ids)));
        assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                writes.preview(grants, (resource, actor, id) -> records.get(x), courier, station,
                        shiftRef, assignmentRef, List.of(y))));
        assertThrows(SecurityException.class, () -> previewTx.executeWithoutResult(s -> {
            assertEquals(selection, writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x, y)));
            denied.set(true);
        }));
        denied.set(false);
        readOnly.set(false);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            var reviewed = writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, List.of(x, y));
            assertNotNull(writes.submit(grants, issued, courier, key, reviewed, amounts));
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_remittance_request WHERE shift_id=?",
                Integer.class, shift));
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
        tx.executeWithoutResult(status -> {
            assertNotNull(writes.submit(grants, issued, courier, key, selection, amounts));
            status.setRollbackOnly();
            assertThrows(IllegalStateException.class, () ->
                    new JdbcRemittanceRequests(source, "TEST").recover(grants, key, selection, amounts));
        });
        var request = raceSameKey(tx, grants, RemittanceAccess.Permission.COD_REMITTANCE_SUBMIT,
                issuer -> writes.submit(issuer, issued, courier, key, selection, amounts));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_remittance_request WHERE shift_id=?",
                Integer.class, shift));
        assertNotNull(request);
        // An earlier submission with an unknown response must be recovered, never offered again.
        assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, List.of(z, x))));
        assertEquals(List.of(new Due(z, 4, 5000)), previewTx.execute(s ->
                writes.preview(grants, issued, courier, station, shiftRef, assignmentRef, List.of(z))).items());
        readOnly.set(true);
        assertEquals(request, tx.execute(s -> legacy.submit(grants, issued, courier, key, selection, amounts.reversed())));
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
                writes.count(grants, null, issued, cashier, station, request, countKey, counted)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                legacy.count(grants, authority, issued, cashier, station, request, countKey, counted)));
        assertThrows(IllegalStateException.class, () -> previewTx.execute(s ->
                legacy.pendingCount(grants, cashier, station, request)));
        var readTx = new TransactionTemplate(new DataSourceTransactionManager(source));
        readTx.setReadOnly(true);
        readOnly.set(true);
        var legacyReads = new JdbcCashierRemittanceReads(source, "TEST");
        assertThrows(IllegalStateException.class, () -> readTx.execute(s -> legacyReads.current(grants, cashier, station)));
        var queries = new JdbcCashierRemittanceReads(source, "TEST", openings);
        var currentDesk = readTx.execute(s -> queries.current(grants, cashier, station));
        assertNotNull(currentDesk);
        assertEquals(new Reference(shift, 1), currentDesk.shift());
        assertEquals(new Reference(desk, 1), currentDesk.assignment());
        var all = CashierRemittanceReads.Filter.ALL;
        var pendingOnly = CashierRemittanceReads.Filter.PENDING;
        var discrepancies = CashierRemittanceReads.Filter.DISCREPANCY;
        var noId = Optional.<UUID>empty();
        var beforeCount = readTx.execute(s -> queries.list(grants, cashier, currentDesk,
                Optional.of(courier), pendingOnly, noId, 10));
        assertNotNull(beforeCount);
        assertEquals(new CashierRemittanceReads.Totals(2, 2, 0, 225001, 225001, 225001, 0, 0, 0, 0),
                beforeCount.totals());
        assertEquals(1, beforeCount.requests().size());
        var pendingLine = beforeCount.requests().getFirst();
        assertEquals(request, pendingLine.requestId());
        assertEquals(2, pendingLine.collections());
        assertEquals(225001, pendingLine.declaredVnd());
        assertEquals(225001, pendingLine.dueVnd());
        assertTrue(pendingLine.count().isEmpty());
        assertTrue(beforeCount.nextAfter().isEmpty());
        assertThrows(UnsupportedOperationException.class, beforeCount.requests()::clear);
        assertThrows(SecurityException.class, () -> readTx.execute(s -> queries.current(grants, cashier, randomUUID())));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                queries.list(grants, courier, currentDesk, noId, all, noId, 10)));
        var altered = new CashierRemittanceReads.Desk(station, currentDesk.shift(), new Reference(desk, 2),
                currentDesk.start(), currentDesk.end());
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, altered, noId, all, noId, 10)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, currentDesk, noId, all, noId, 0)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, currentDesk, noId, all, Optional.of(randomUUID()), 10)));
        assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
            assertEquals(beforeCount, queries.list(grants, cashier, currentDesk, noId, all, noId, 10));
            denied.set(true);
        }));
        denied.set(false);
        var originals = new JdbcRemittanceRequests(source, "TEST");
        var awaiting = readTx.execute(s -> originals.history(grants, key, selection, amounts.reversed()));
        assertEquals(request, awaiting.requestId());
        assertEquals(selection, awaiting.reviewed());
        assertEquals(2, awaiting.lines().size());
        assertTrue(awaiting.lines().stream().allMatch(line -> line.count().isEmpty()));
        assertThrows(UnsupportedOperationException.class, awaiting.lines()::clear);
        CourierRemittanceHistory mobile = new JdbcRemittanceRequests(source, "TEST");
        var observed = selection.items().reversed().stream().map(due -> new CourierRemittanceHistory.Item(
                due.collectionId(), due.assignmentVersion(), due.dueVnd(), amounts.stream()
                        .filter(a -> a.collectionId().equals(due.collectionId())).findFirst().orElseThrow().declaredVnd())).toList();
        var observedCommand = new CourierRemittanceHistory.Original(shiftRef, assignmentRef, observed);
        // Internal receipt lookup remains legal with READ alone. The HTTP command port must
        // require SUBMIT even when it recognizes the exact original and takes the replay path.
        var commandPort = new JdbcCourierRemittanceSubmissions(source,
                (proof, owner, shipment, attempt, obligation) -> fail("Replay cannot re-collect"),
                "TEST", "SIMULATED_VND_1");
        assertTrue(readOnly.get());
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                commandPort.submit(grants, courier, station, key, observedCommand)));
        readOnly.set(false);
        assertEquals(request, tx.execute(s -> commandPort.submit(grants, courier, station, key, observedCommand)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                commandPort.submit(grants, courier, station, key, new CourierRemittanceHistory.Original(
                        shiftRef, assignmentRef, List.of(observed.getFirst())))));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertEquals(request, commandPort.submit(grants, courier, station, key, observedCommand));
            denied.set(true);
        }));
        denied.set(false);
        readOnly.set(true);
        var waiting = readTx.execute(s -> mobile.lookup(grants, courier, station, key, observedCommand));
        assertEquals(request, waiting.requestId());
        assertEquals(awaiting.submittedAt(), waiting.submittedAt());
        assertEquals(awaiting.lines(), waiting.lines());
        com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptPostgresCases.verify(
                readTx, grants, mobile, courier, station, key, observedCommand, waiting);
        // The second request must finish in a separate transaction while the first still holds
        // its shared lock. Neither lookup can create a count or require a write permission.
        try (var worker = Executors.newSingleThreadExecutor()) {
            readTx.executeWithoutResult(s -> {
                var first = mobile.lookup(grants, courier, station, key, observedCommand);
                assertEquals(waiting, first);
                var concurrent = worker.submit(() -> readTx.execute(other ->
                        mobile.lookup(grants, courier, station, key, observedCommand)));
                try {
                    assertEquals(first, concurrent.get(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                    throw new AssertionError(e);
                }
            });
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        assertThrows(UnsupportedOperationException.class, waiting.lines()::clear);
        assertThrows(IllegalArgumentException.class, () -> new CourierRemittanceHistory.Original(shiftRef,
                assignmentRef, List.of(observed.getFirst(), observed.getFirst())));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                mobile.lookup(grants, courier, station, randomUUID(), observedCommand)));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                mobile.lookup(grants, randomUUID(), station, key, observedCommand)));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                mobile.lookup(grants, courier, randomUUID(), key, observedCommand)));
        var wrongDeskRevision = new CourierRemittanceHistory.Original(shiftRef, new Reference(desk, 2), observed);
        assertThrows(IllegalArgumentException.class, () -> readTx.execute(s ->
                mobile.lookup(grants, courier, station, key, wrongDeskRevision)));
        assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
            assertEquals(waiting, mobile.lookup(grants, courier, station, key, observedCommand));
            denied.set(true);
        }));
        denied.set(false);
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                originals.history(grants, randomUUID(), selection, amounts)));
        var foreign = new Selection(courier, randomUUID(), shift, 1, desk, 1, selection.items());
        assertThrows(SecurityException.class, () -> readTx.execute(s -> originals.history(grants, key, foreign, amounts)));
        var other = new Selection(randomUUID(), station, shift, 1, desk, 1, selection.items());
        assertThrows(SecurityException.class, () -> readTx.execute(s -> originals.history(grants, key, other, amounts)));
        assertThrows(IllegalArgumentException.class, () -> readTx.execute(s ->
                originals.history(grants, key, selection, List.of(new Declaration(x, 100000), new Declaration(y, 125001)))));
        assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
            assertEquals(awaiting, originals.history(grants, key, selection, amounts));
            denied.set(true);
        }));
        denied.set(false);
        var counter = new JdbcCashierCounts(source, (a, b, c, d, e) -> {
            throw new AssertionError("Read or replay must never create a new count");
        }, "TEST", "SIMULATED_VND_1", openings);
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                counter.preview(grants, authority, cashier, station, request, shiftRef, assignmentRef)));
        readOnly.set(false);
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                counter.preview(grants, authority, cashier, station, request, shiftRef, new Reference(desk, 2))));
        var form = readTx.execute(s ->
                counter.preview(grants, authority, cashier, station, request, shiftRef, assignmentRef));
        assertEquals(request, form.requestId());
        assertEquals(courier, form.courierId());
        var observations = counted.stream().map(c -> new Observation(c.collectionId(), false, c.notes().stream()
                .map(n -> new Note(n.denominationVnd(), n.quantity())).toList())).toList();
        var command = new Command(form, observations);
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> counter.confirm(grants, authority,
                cashier, station, countKey, new Command(form, List.of(observations.getFirst())))));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> counter.confirm(grants, authority,
                cashier, station, countKey, new Command(form, List.of(new Observation(x, false, List.of()), observations.getLast())))));
        readOnly.set(true);
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                counter.receipt(grants, cashier, station, countKey, command)));
        var preview = readTx.execute(s -> writes.pendingCount(grants, cashier, station, request));
        assertNotNull(preview);
        assertEquals(request, preview.requestId());
        assertEquals(cashier, preview.cashierId());
        assertEquals(selection, preview.selection());
        assertEquals("SIMULATED_VND_1", preview.policyVersion());
        assertEquals(java.util.Set.copyOf(amounts), java.util.Set.copyOf(preview.declarations()));
        assertThrows(UnsupportedOperationException.class, () -> preview.declarations().clear());
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                writes.pendingCount(grants, courier, station, request)));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                writes.pendingCount(grants, cashier, randomUUID(), request)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                writes.pendingCount(grants, cashier, station, randomUUID())));
        assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
            assertEquals(preview, writes.pendingCount(grants, cashier, station, request));
            denied.set(true);
        }));
        denied.set(false);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, countKey, counted)));
        readOnly.set(false);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, courier, station, request, countKey, counted)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, randomUUID(), request, countKey, counted)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, countKey, List.of(shortLine))));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(writes.count(grants, authority, issued, cashier, station, request, countKey, counted));
            denied.set(true);
        }));
        denied.set(false);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        // A provisional count may be read back by its writer only. Even a filtered journal
        // exposes totals for the whole shift, and a closing preview must use durable receipts.
        for (boolean journalRead : List.of(true, false)) {
            tx.executeWithoutResult(status -> {
                assertNotNull(writes.count(grants, authority, issued, cashier, station, request, countKey, counted));
                status.setRollbackOnly();
                if (journalRead) assertThrows(IllegalStateException.class, () ->
                        queries.list(grants, cashier, currentDesk, Optional.of(randomUUID()), all, noId, 10));
                else assertThrows(IllegalStateException.class, () ->
                        new JdbcRemittanceClosures(source, "TEST", openings)
                                .review(grants, issued, cashier, currentDesk, null, Map.of(), Map.of()));
            });
        }
        // A count outside the visible filter also invalidates the totals, even when the page stays empty.
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            var filtered = queries.list(grants, cashier, currentDesk, Optional.of(randomUUID()), all, noId, 10);
            assertTrue(filtered.requests().isEmpty());
            assertEquals(beforeCount.totals(), filtered.totals());
            assertNotNull(writes.count(grants, authority, issued, cashier, station, request, countKey, counted));
        }));
        // Reading a pending receipt then counting it in this very transaction must invalidate the read.
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            assertEquals(awaiting, originals.history(grants, key, selection, amounts));
            assertNotNull(writes.count(grants, authority, issued, cashier, station, request, countKey, counted));
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        for (boolean courierHistory : List.of(true, false)) {
            tx.executeWithoutResult(status -> {
                assertNotNull(writes.count(grants, authority, issued, cashier, station, request, countKey, counted));
                status.setRollbackOnly();
                if (courierHistory) assertThrows(IllegalStateException.class, () ->
                        originals.history(grants, key, selection, amounts));
                else assertThrows(IllegalStateException.class, () ->
                        originals.recoverCount(grants, cashier, countKey, request, selection, "SIMULATED_VND_1", counted));
            });
        }
        var close = new JdbcRemittanceClosures(source, "TEST", openings);
        JdbcRemittanceClosures.Possession unverified = (resource, reviewed, line, proof) -> {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            assertEquals(currentDesk.shift(), reviewed.shift());
            assertEquals(request, line.item().scope().request().id());
            assertEquals(new Pending(Holder.UNKNOWN), line.item().evidence());
            assertNull(proof);
        };
        var uncounted = readTx.execute(s -> close.review(grants, issued, cashier, currentDesk, unverified,
                Map.of(x, new Pending(Holder.UNKNOWN), y, new Pending(Holder.UNKNOWN)), Map.of()));
        // Count wins. A close cannot freeze the previously reviewed pending amounts.
        var receipt = raceWithReplay(tx, jdbc,
                () -> writes.count(grants, authority, issued, cashier, station, request, countKey, counted),
                () -> close.close(grants, issued, unverified, cashier, randomUUID(), uncounted, Map.of()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_shift_close_item WHERE shift_id=?",
                Integer.class, shift));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        assertNotNull(receipt);
        readOnly.set(true);
        var confirmed = readTx.execute(s -> counter.receipt(grants, cashier, station, countKey, command));
        assertEquals(2, confirmed.lines().size());
        for (var line : confirmed.lines()) {
            assertEquals(receipt, line.count().orElseThrow().receiptId());
            assertTrue(line.count().orElseThrow().discrepancy());
        }
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                counter.confirm(grants, authority, cashier, station, countKey, command)));
        assertThrows(IllegalArgumentException.class, () -> readTx.execute(s -> counter.receipt(grants, cashier,
                station, countKey, new Command(form, List.of(observations.getFirst(),
                        new Observation(y, false, List.of(new Note(1000, 134))))))));
        readOnly.set(false);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                counter.confirm(grants, ShiftLifecyclePostgresCases.noSubmitterProof(authority),
                        cashier, station, countKey, command)));
        var mismatchedManagers = ShiftLifecyclePostgresCases.countProof(source, station, cashier, List.of(randomUUID()));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                counter.confirm(grants, mismatchedManagers, cashier, station, countKey, command)));
        assertEquals(confirmed, tx.execute(s -> counter.confirm(grants, authority, cashier, station, countKey, command)));
        readOnly.set(true);
        var historical = readTx.execute(s -> originals.history(grants, key, selection, amounts));
        assertEquals(awaiting.submittedAt(), historical.submittedAt());
        assertEquals(request, historical.requestId());
        assertEquals(2, historical.lines().size());
        for (var line : historical.lines()) {
            boolean shortItem = x.equals(line.collectionId());
            var item = line.count().orElseThrow();
            assertEquals(receipt, item.receiptId());
            assertTrue(item.discrepancy());
            assertEquals(shortItem ? 91001 : 134000, item.countedVnd());
            assertEquals(shortItem ? 91001 : 125000, item.acceptedVnd());
            assertEquals(shortItem ? 9000 : 0, item.outstandingVnd());
            assertEquals(shortItem ? 0 : 9000, item.excessVnd());
        }
        assertFalse(historical.toString().contains(request.toString()));
        var countedHistory = readTx.execute(s -> mobile.lookup(grants, courier, station, key, observedCommand));
        assertEquals(historical.lines(), countedHistory.lines());
        com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptPostgresCases.verify(
                readTx, grants, mobile, courier, station, key, observedCommand, countedHistory);
        assertEquals(waiting.submittedAt(), countedHistory.submittedAt());
        assertFalse(countedHistory.toString().contains(request.toString()));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                writes.pendingCount(grants, cashier, station, request)));
        assertEquals(receipt, tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, countKey, counted.reversed())));
        var differentNotes = new Observed(y, 134000, List.of(new NoteCount(1000, 134)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, countKey, List.of(shortLine, differentNotes))));
        denied.set(true);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, countKey, counted)));
        denied.set(false);
        readOnly.set(false);
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, request, randomUUID(), counted)));
        assertEquals(2, jdbc.queryForObject("""
                SELECT count(DISTINCT discrepancy_id) FROM finance.cod_count_item WHERE request_id=? AND
                    ((collection_id=? AND accepted_vnd=91001 AND outstanding_vnd=9000 AND excess_vnd=0)
                    OR (collection_id=? AND accepted_vnd=125000 AND outstanding_vnd=0 AND excess_vnd=9000))
                """, Integer.class, request, x, y));
        var legacyClose = new JdbcRemittanceClosures(source, "TEST");
        var closeKey = randomUUID();
        var assigned = new Reference(desk, 1);
        var originalShift = new Reference(shift, 1);
        var current = jdbc.queryForObject("""
                SELECT starts_at,ends_at FROM finance.cod_cashier_shift_revision WHERE shift_id=? AND revision=1
                """, (rs, n) -> new CashierShift(originalShift, assigned, station, cashier,
                rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(), true), shift);
        var requestScope = new Scope(new Reference(request, 1), originalShift, assigned, station, courier);
        var original = new ArrayList<Outstanding>();
        var journal = new ArrayList<Item>();
        for (var due : selection.items()) {
            original.add(new Outstanding(requestScope, records.get(due.collectionId()), 0, due.dueVnd()));
            var count = jdbc.queryForObject("""
                    SELECT counted_vnd,accepted_vnd,discrepancy_id FROM finance.cod_count_item
                    WHERE request_id=? AND collection_id=?
                    """, (rs, n) -> new Counted(new Reference(receipt, 1), cashier, rs.getLong(1), rs.getLong(2),
                        Optional.of(new Reference(rs.getObject(3, UUID.class), 1))), request, due.collectionId());
            journal.add(new Item(requestScope, due.collectionId(), count));
        }
        var stale = CashierShiftSummary.prepare(current, original, journal);
        var beforePending = readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, null, Map.of(), Map.of()));
        assertEquals(stale.lines(), beforePending.lines());
        var pending = new Selection(courier, station, shift, 1, desk, 1, List.of(new Due(z, 4, 5000)));
        for (boolean journalRead : List.of(true, false)) {
            tx.executeWithoutResult(status -> {
                var temporary = writes.submit(grants, issued, courier, randomUUID(), pending,
                        List.of(new Declaration(z, 5000)));
                status.setRollbackOnly();
                if (journalRead) assertThrows(IllegalStateException.class, () ->
                        queries.list(grants, cashier, currentDesk, noId, all, noId, 1));
                else assertThrows(IllegalStateException.class, () ->
                        writes.pendingCount(grants, cashier, station, temporary));
            });
        }
        var next = tx.execute(s -> writes.submit(grants, issued, courier, randomUUID(), pending,
                List.of(new Declaration(z, 5000))));
        readTx.executeWithoutResult(s -> {
            var firstPage = queries.list(grants, cashier, currentDesk, noId, all, noId, 1);
            assertEquals(List.of(next), firstPage.requests().stream().map(CashierRemittanceReads.Request::requestId).toList());
            assertEquals(Optional.of(next), firstPage.nextAfter());
            var wholeShift = new CashierRemittanceReads.Totals(3, 1, 2, 230001, 230001, 5000, 225001, 216001, 9000, 9000);
            assertEquals(wholeShift, firstPage.totals());
            assertEquals(wholeShift, queries.list(grants, cashier, currentDesk, Optional.of(randomUUID()),
                    all, noId, 10).totals());
            var secondPage = queries.list(grants, cashier, currentDesk, noId, all, firstPage.nextAfter(), 1);
            assertEquals(wholeShift, secondPage.totals());
            assertEquals(1, secondPage.requests().size());
            assertTrue(secondPage.nextAfter().isEmpty());
            assertEquals(request, secondPage.requests().getFirst().requestId());
            var totals = secondPage.requests().getFirst().count().orElseThrow();
            assertEquals(receipt, totals.receiptId());
            assertEquals(225001, totals.countedVnd());
            assertEquals(216001, totals.acceptedVnd());
            assertEquals(9000, totals.excessVnd());
            assertEquals(9000, totals.outstandingVnd());
            assertEquals(2, totals.discrepancies());
            assertEquals(secondPage, queries.list(grants, cashier, currentDesk, Optional.of(courier), discrepancies, noId, 10));
            assertTrue(queries.list(grants, cashier, currentDesk, noId, CashierRemittanceReads.Filter.MATCHED, noId, 10)
                    .requests().isEmpty());
            assertTrue(queries.list(grants, cashier, currentDesk, Optional.of(randomUUID()), all, noId, 10)
                    .requests().isEmpty());
            assertEquals(firstPage.requests(), queries.list(grants, cashier, currentDesk, noId, pendingOnly, noId, 10).requests());
        });
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, currentDesk, noId, pendingOnly, Optional.of(request), 10)));
        var nextScope = new Scope(new Reference(next, 1), originalShift, assigned, station, courier);
        original.add(new Outstanding(nextScope, records.get(z), 0, 5000));
        journal.add(new Item(nextScope, z, new Pending(Holder.COURIER)));
        var summary = CashierShiftSummary.prepare(current, original, journal);
        var possessionId = randomUUID();
        var proofs = Map.of(z, possessionId);
        JdbcRemittanceClosures.Possession witnessed = (resource, checkedShift, line, proof) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            if (!current.equals(checkedShift) || !line.item().scope().equals(nextScope)
                    || !line.item().collectionId().equals(z) || !possessionId.equals(proof)) throw new SecurityException();
        };
        var holders = Map.of(z, new Pending(Holder.COURIER));
        var prepared = readTx.execute(s -> close.review(grants, issued, cashier, currentDesk, witnessed, holders, proofs));
        assertEquals(summary.lines(), prepared.lines());
        assertEquals(current, prepared.shift());
        assertEquals(230001, prepared.dueVnd());
        assertEquals(225001, prepared.confirmedCountedVnd());
        assertEquals(216001, prepared.acceptedVnd());
        var screen = JdbcRemittanceClosures.preview(prepared);
        assertEquals(currentDesk, screen.desk());
        assertEquals(readTx.execute(s -> queries.list(grants, cashier, currentDesk,
                Optional.of(randomUUID()), all, noId, 1).totals()), screen.totals());
        assertEquals(List.of(new JdbcRemittanceClosures.WaitingCash(z, Holder.COURIER, 5000)), screen.pending());
        assertThrows(UnsupportedOperationException.class, () -> screen.pending().clear());
        assertFalse(screen.toString().contains(z.toString()));
        assertFalse(screen.pending().getFirst().toString().contains(z.toString()));
        assertTrue(JdbcRemittanceClosures.preview(beforePending).pending().isEmpty());
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed, Map.of(), proofs)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, null, holders, proofs)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed, holders, Map.of())));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed,
                        Map.of(z, new Pending(Holder.UNKNOWN), x, new Pending(Holder.UNKNOWN)), Map.of())));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed, holders, Map.of(z, randomUUID()))));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, (resource, actor, id) -> null, cashier, currentDesk, witnessed, holders, proofs)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, (resource, actor, id) -> records.get(x), cashier, currentDesk, witnessed, holders, proofs)));
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                close.review(grants, issued, courier, currentDesk, witnessed, holders, proofs)));
        var unresolved = readTx.execute(s -> close.review(grants, issued, cashier, currentDesk,
                (resource, checked, line, proof) -> {
                    assertSame(resource, TransactionSynchronizationManager.getResource(source));
                    assertEquals(current, checked);
                    assertEquals(z, line.item().collectionId());
                    assertEquals(new Pending(Holder.UNKNOWN), line.item().evidence());
                    assertNull(proof);
                }, Map.of(z, new Pending(Holder.UNKNOWN)), Map.of()));
        assertEquals(prepared.acceptedVnd(), unresolved.acceptedVnd());
        var uncertain = JdbcRemittanceClosures.preview(unresolved);
        assertEquals(screen.totals(), uncertain.totals());
        assertEquals(Holder.UNKNOWN, uncertain.pending().getFirst().holder());
        assertNotEquals(screen, uncertain);
        assertEquals(1, unresolved.lines().stream().filter(line -> line.item().evidence() instanceof Pending).count());
        readOnly.set(true);
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed, holders, proofs)));
        readOnly.set(false);
        try {
            assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
                assertNotNull(close.review(grants, issued, cashier, currentDesk, witnessed, holders, proofs));
                denied.set(true);
            }));
        } finally { denied.set(false); }
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.close(grants, issued, witnessed, cashier, closeKey, beforePending, Map.of())));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.close(grants, issued, null, cashier, closeKey, summary, proofs)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                close.close(grants, issued, witnessed, cashier, closeKey, summary, Map.of(z, randomUUID()))));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(close.close(grants, issued, witnessed, cashier, closeKey, summary, proofs));
            denied.set(true);
        }));
        denied.set(false);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_shift_close_item WHERE shift_id=?",
                Integer.class, shift));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                legacyClose.close(grants, issued, witnessed, cashier, closeKey, summary, proofs)));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(close.close(grants, issued, witnessed, cashier, closeKey, summary, proofs));
            active.set(false);
        }));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, currentDesk, noId, all, noId, 10)));
        assertEquals(historical, readTx.execute(s -> originals.history(grants, key, selection, amounts)));
        active.set(true);
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.recoverClosing(grants, cashier, currentDesk, closeKey)));
        // Lookup must not turn an uncommitted close into a historical receipt, even via a new reader.
        for (var path : List.of("lookup", "history", "recovery", "replay")) {
            tx.executeWithoutResult(status -> {
                var writing = close.close(grants, issued, witnessed, cashier, closeKey, prepared, proofs);
                var sameTx = new CashierRemittanceReads.Desk(station, writing, currentDesk.assignment(),
                        currentDesk.start(), currentDesk.end());
                status.setRollbackOnly();
                assertThrows(IllegalStateException.class, () -> {
                    switch (path) {
                        case "lookup" -> queries.recoverClosing(grants, cashier, currentDesk, closeKey);
                        case "history" -> queries.history(grants, cashier, sameTx, noId, all, noId, 10);
                        case "recovery" -> legacyClose.recover(grants, cashier, closeKey, prepared, proofs);
                        case "replay" -> close.close(grants, issued, witnessed, cashier, closeKey, prepared, proofs);
                        default -> fail("unexpected lookup");
                    }
                }, path);
            });
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_shift_close_item WHERE shift_id=?",
                    Integer.class, shift));
        }
        // The preview was valid. A new close must revalidate V91 in the write transaction.
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.close(grants, null, witnessed, cashier, closeKey, prepared, proofs)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.close(grants, (resource, owner, id) -> records.get(x), witnessed,
                        cashier, closeKey, prepared, proofs)));
        var seen = new java.util.HashSet<UUID>();
        JdbcRemittancePostings.CollectionProof revokedDelivery = (resource, owner, id) -> {
            assertTrue(seen.add(id));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new SecurityException(); }
            });
            return issued.requireOriginal(resource, owner, id);
        };
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                close.close(grants, revokedDelivery, witnessed, cashier, closeKey, prepared, proofs)));
        assertEquals(java.util.Set.of(x, y, z), seen);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_shift_close_item WHERE shift_id=?",
                Integer.class, shift));
        // Both contenders must actually be waiting on a database lock before the first
        // close commits. A second close with the same key recovers the immutable receipt,
        // while a late count cannot change this shift's pending line.
        var closed = raceWithReplay(tx, jdbc,
                () -> close.close(grants, issued, witnessed, cashier, closeKey, prepared, proofs),
                () -> writes.count(grants, authority, issued, cashier, station, next, randomUUID(),
                        List.of(new Observed(z, 5000, List.of(new NoteCount(5000, 1))))));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM finance.cod_cashier_shift_revision
                WHERE shift_id=? AND original_key=? AND closed
                """, Integer.class, shift, closeKey));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, next));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                close.review(grants, issued, cashier, currentDesk, witnessed, holders, proofs)));
        assertEquals(closed, readTx.execute(s -> legacyClose.recover(grants, cashier, closeKey, summary, proofs)));
        // The original key must not authenticate a different shift interval, even by one PG microsecond.
        for (var changed : List.of(
                new CashierShift(originalShift, assigned, station, cashier,
                        current.start().minusNanos(1000), current.end(), true),
                new CashierShift(originalShift, assigned, station, cashier,
                        current.start(), current.end().plusNanos(1000), true))) {
            var mismatched = CashierShiftSummary.prepare(changed, original, journal);
            assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                    legacyClose.recover(grants, cashier, closeKey, mismatched, proofs)));
            assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                    close.close(grants, issued, witnessed, cashier, closeKey, mismatched, proofs)));
        }
        assertEquals(new Reference(shift, 2), closed);
        var closedDesk = new CashierRemittanceReads.Desk(station, closed, assigned, current.start(), current.end());
        var history = new JdbcCashierRemittanceReads(source, "TEST");
        // New reader, no prior summary, per-line proofs or live opening source.
        readOnly.set(true);
        try {
            assertEquals(closedDesk, readTx.execute(s -> history.recoverClosing(grants, cashier, currentDesk, closeKey)));
            for (var wrong : List.of(key, countKey, randomUUID(), new UUID(0, 0))) {
                assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                        history.recoverClosing(grants, cashier, currentDesk, wrong)));
            }
            assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                    history.recoverClosing(grants, cashier, currentDesk, null)));
            for (var wrong : List.of(closedDesk,
                    new CashierRemittanceReads.Desk(station, originalShift, new Reference(desk, 2), current.start(), current.end()),
                    new CashierRemittanceReads.Desk(station, originalShift, assigned, current.start(), current.end().plusNanos(1000)))) {
                assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                        history.recoverClosing(grants, cashier, wrong, closeKey)));
            }
            assertThrows(SecurityException.class, () -> readTx.execute(s ->
                    history.recoverClosing(grants, courier, currentDesk, closeKey)));
            var foreignDesk = new CashierRemittanceReads.Desk(randomUUID(), originalShift, assigned, current.start(), current.end());
            assertThrows(SecurityException.class, () -> readTx.execute(s ->
                    history.recoverClosing(grants, cashier, foreignDesk, closeKey)));
            assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
                assertEquals(closedDesk, history.recoverClosing(grants, cashier, currentDesk, closeKey));
                denied.set(true);
            }));
        } finally {
            denied.set(false);
            readOnly.set(false);
        }
        readTx.executeWithoutResult(s -> {
            var prior = history.history(grants, cashier, closedDesk, noId, all, noId, 1);
            assertEquals(closedDesk, prior.desk());
            assertEquals(new CashierRemittanceReads.Totals(3, 1, 2, 230001, 230001, 5000, 225001, 216001, 9000, 9000),
                    prior.totals());
            assertEquals(next, prior.requests().getFirst().requestId());
            assertTrue(prior.requests().getFirst().count().isEmpty());
            var older = history.history(grants, cashier, closedDesk, noId, all, prior.nextAfter(), 1);
            assertEquals(receipt, older.requests().getFirst().count().orElseThrow().receiptId());
            assertEquals(older, history.history(grants, cashier, closedDesk, Optional.of(courier), discrepancies, noId, 10));
        });
        for (var wrong : List.of(currentDesk,
                new CashierRemittanceReads.Desk(station, closed, new Reference(desk, 2), current.start(), current.end()),
                new CashierRemittanceReads.Desk(station, closed, assigned, current.start(), current.end().plusNanos(1000)))) {
            assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                    history.history(grants, cashier, wrong, noId, all, noId, 10)));
        }
        assertThrows(SecurityException.class, () -> readTx.execute(s ->
                history.history(grants, courier, closedDesk, noId, all, noId, 10)));
        assertThrows(SecurityException.class, () -> readTx.executeWithoutResult(s -> {
            assertNotNull(history.history(grants, cashier, closedDesk, noId, all, noId, 10));
            denied.set(true);
        }));
        denied.set(false);
        assertEquals(historical, readTx.execute(s -> originals.history(grants, key, selection, amounts)));
        // Both connections must read the committed receipt while the other's shared lock is still held.
        com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptPostgresCases.verify(
                readTx, grants, mobile, courier, station, key, observedCommand, countedHistory);
        assertEquals(request, raceSameKey(readTx, grants, RemittanceAccess.Permission.COD_REMITTANCE_READ,
                proof -> {
                    var lookup = mobile.lookup(proof, courier, station, key, observedCommand);
                    assertEquals(countedHistory, lookup);
                    return lookup.requestId();
                }));
        assertEquals(countedHistory, readTx.execute(s -> new JdbcRemittanceRequests(source, "TEST")
                .lookup(grants, courier, station, key, observedCommand)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s -> queries.current(grants, cashier, station)));
        assertThrows(IllegalStateException.class, () -> readTx.execute(s ->
                queries.list(grants, cashier, currentDesk, noId, all, noId, 10)));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM finance.cod_cashier_shift_revision
                WHERE shift_id=? AND closed AND item_count=3 AND pending_count=1 AND discrepancy_count=2
                    AND due_vnd=230001 AND declared_vnd=230001 AND counted_vnd=225001 AND accepted_vnd=216001
                """, Integer.class, shift));
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM finance.cod_shift_close_item
                WHERE shift_id=? AND collection_id=? AND holder='COURIER' AND holder_proof_id=?
                  AND count_receipt_id IS NULL
                """, Integer.class, shift, z, possessionId));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                writes.count(grants, authority, issued, cashier, station, next, randomUUID(),
                        List.of(new Observed(z, 5000, List.of(new NoteCount(5000, 1)))))));
        readOnly.set(true);
        assertEquals(receipt, tx.execute(s -> writes.count(grants, authority, issued, cashier, station, request, countKey, counted)));
        assertEquals(request, tx.execute(s -> writes.submit(grants, issued, courier, key, selection, amounts)));
        assertEquals(closed, tx.execute(s -> close.close(grants, (resource, owner, id) ->
                fail("A committed receipt needs only current history authority"), null, cashier, closeKey, summary, proofs)));
        tx.setReadOnly(true);
        assertEquals(closed, tx.execute(s -> close.recover(grants, cashier, closeKey, summary, proofs)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.recover(grants, cashier, randomUUID(), summary, proofs)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                close.recover(grants, cashier, closeKey, summary, Map.of(z, randomUUID()))));
        denied.set(true);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                close.recover(grants, cashier, closeKey, summary, proofs)));
    }

    private static <T> T raceWithReplay(TransactionTemplate tx, JdbcTemplate jdbc,
                                        java.util.function.Supplier<T> command, Runnable conflicting) {
        try (var workers = Executors.newFixedThreadPool(2)) {
            var pids = new java.util.concurrent.ArrayBlockingQueue<Integer>(2);
            var written = new CountDownLatch(1);
            var replay = workers.submit(() -> {
                await(written);
                return tx.execute(s -> {
                    pids.add(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return command.get();
                });
            });
            var late = workers.submit(() -> {
                await(written);
                assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
                    pids.add(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    conflicting.run();
                }));
            });
            var original = tx.execute(s -> {
                var result = command.get();
                written.countDown();
                long start = System.nanoTime();
                while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(4)) {
                    if (pids.size() == 2 && Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT count(DISTINCT pid)=2 FROM pg_catalog.pg_locks
                            WHERE pid=ANY(?::int[]) AND NOT granted AND locktype='advisory'
                            """, Boolean.class, (Object) pids.toArray(Integer[]::new)))) return result;
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                throw new AssertionError("Replay and competing command did not contend on the shift");
            });
            late.get(10, TimeUnit.SECONDS);
            assertEquals(original, replay.get(10, TimeUnit.SECONDS));
            return original;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new AssertionError(e);
        }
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

    static Recorded read(JdbcTemplate jdbc, UUID id, UUID courier) {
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
