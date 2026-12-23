package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierAssignments;
import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.finance.api.CourierRemittanceSelections;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.Choice;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.internal.domain.CashierCountReview;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary;
import java.util.Map;
import java.util.Optional;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.api.RemittanceHolders.Holder;
import com.elogistic.backend.finance.api.RemittanceHolders.Statement;
import com.elogistic.backend.finance.internal.domain.CashierShift.State;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.NoteCount;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import java.util.concurrent.CountDownLatch;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated owner transactions. The issuer is a test double, not Workforce admission. */
public final class ShiftLifecyclePostgresCases {
    private ShiftLifecyclePostgresCases() {}

    static CashierShiftAccess countProof(DataSource source, UUID station, UUID cashier, List<UUID> managers) {
        return new Proof(source, Action.COUNT, station, cashier, cashier, managers, new AtomicBoolean());
    }

    private record Proof(DataSource source, Action expected, UUID station, UUID actor, UUID target,
                         List<UUID> history, AtomicBoolean revoked) implements CashierShiftAccess {
        @Override public void requireCurrent(Object resource, Action action, UUID actorId, UUID stationId, UUID cashier) {
            if (revoked.get() || action != expected || !station.equals(stationId) || !actor.equals(actorId)
                    || !target.equals(cashier) || resource != TransactionSynchronizationManager.getResource(source))
                throw new SecurityException();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (revoked.get()) throw new SecurityException();
                }
            });
        }

        @Override public void requireDistinctSubmitter(Object resource, UUID stationId, UUID cashier, UUID courier) {
            requireCurrent(resource, Action.COUNT, cashier, stationId, cashier);
            if (courier == null || cashier.equals(courier)) throw new SecurityException();
        }

        @Override public void requireDistinct(Object resource, Action action, UUID actorId, UUID stationId,
                                              UUID cashier, List<UUID> managers) {
            requireCurrent(resource, action, actorId, stationId, cashier);
            if (!history.equals(managers) || managers.contains(cashier)) throw new SecurityException();
            assertThrows(UnsupportedOperationException.class, () -> managers.add(randomUUID()));
        }
    }

    /** All normal actor checks pass but the two account records cannot prove distinct people. */
    static CashierShiftAccess noSubmitterProof(CashierShiftAccess delegate) {
        return new CashierShiftAccess() {
            public void requireCurrent(Object r, Action a, UUID actor, UUID site, UUID target) {
                delegate.requireCurrent(r, a, actor, site, target);
            }
            public void requireDistinct(Object r, Action a, UUID actor, UUID site, UUID target, List<UUID> managers) {
                delegate.requireDistinct(r, a, actor, site, target, managers);
            }
        };
    }

    public static void verify(DataSource source, UUID courier, UUID collection) throws Exception {
        var shifts = new JdbcCashierShiftCommands(source, "TEST");
        var store = new JdbcRemittanceShifts(source, "TEST", shifts.openings());
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var jdbc = new JdbcTemplate(source);
        var site = randomUUID();
        var manager = randomUUID();
        var first = randomUUID();
        var second = randomUUID();
        var key = randomUUID();
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var start = now.minusSeconds(60);
        var end = now.plusSeconds(3600);
        var revoked = new AtomicBoolean();
        var assign = new Proof(source, Action.ASSIGN, site, manager, first, List.of(), revoked);
        assertThrows(IllegalStateException.class, () -> shifts.assign(assign, manager, site, first, key, start, end));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                shifts.assign(assign, manager, randomUUID(), first, key, start, end)));
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            shifts.assign(assign, manager, site, first, key, start, end);
            revoked.set(true);
        }));
        revoked.set(false);
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_cashier_shift_revision WHERE station_id=?",
                Integer.class, site));
        // Unknown key cannot turn a lookup after rollback into a new assignment.
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                shifts.recoverAssignment(assign, manager, site, first, key, start, end)));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_cashier_shift_revision WHERE station_id=?",
                Integer.class, site));
        // An uncommitted revision is visible to its writer, but is not a recoverable receipt.
        tx.executeWithoutResult(s -> {
            shifts.assign(assign, manager, site, first, key, start, end);
            assertThrows(IllegalStateException.class, () ->
                    shifts.recoverAssignment(assign, manager, site, first, key, start, end));
            s.setRollbackOnly();
        });
        // Simultaneous copies of the same command return one receipt and one shift.
        var barrier = new CyclicBarrier(2);
        java.util.concurrent.Callable<JdbcCashierShiftCommands.Receipt> submit = () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return tx.execute(s -> shifts.assign(assign, manager, site, first, key, start, end));
        };
        JdbcCashierShiftCommands.Receipt original;
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(submit);
            var b = pool.submit(submit);
            original = a.get(15, TimeUnit.SECONDS);
            assertEquals(original, b.get(15, TimeUnit.SECONDS));
        }
        var assigned = original.shift();
        CashierAssignments operations = new JdbcCashierAssignments(source, "TEST");
        var initialPlan = new CashierAssignments.Assign(start, end);
        var initial = new CashierAssignments.Receipt(assigned.shift(), assigned.assignment(), original.recordedAt());
        assertEquals(initial, tx.execute(s -> operations.confirm(assign, manager, site, first, key, initialPlan)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                operations.receipt(assign, manager, site, first, randomUUID(), initialPlan)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                operations.receipt(assign, manager, randomUUID(), first, key, initialPlan)));
        assertEquals(State.ASSIGNED, assigned.state());
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                shifts.assign(assign, manager, site, first, key, start, end.plusSeconds(1))));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                shifts.assign(assign, manager, site, first, randomUUID(), start, end)));
        RemittanceAccess read = (resource, audience, actor, station, permission) -> {
            if (!site.equals(station) || permission != RemittanceAccess.Permission.COD_CASHIER_READ)
                throw new SecurityException();
        };
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                store.forJournal(read, first, site, assigned.shift(), assigned.assignment())));
        var queries = new JdbcCashierRemittanceReads(source, "TEST", shifts.openings());
        var preview = new TransactionTemplate(new DataSourceTransactionManager(source));
        preview.setReadOnly(true);
        assertEquals(original, preview.execute(s ->
                shifts.recoverAssignment(assign, manager, site, first, key, start, end)));
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                shifts.recoverAssignment(assign, manager, site, first, key, start, end.plusSeconds(1))));
        assertThrows(SecurityException.class, () -> preview.execute(s ->
                shifts.recoverAssignment(assign, manager, randomUUID(), first, key, start, end)));
        assertThrows(SecurityException.class, () -> preview.execute(s ->
                shifts.recoverAssignment(assign, manager, site, second, key, start, end)));
        var desk = preview.execute(s -> queries.assigned(read, first, site));
        assertEquals(assigned.shift(), desk.shift());
        assertEquals(assigned.assignment(), desk.assignment());
        assertThrows(SecurityException.class, () -> preview.execute(s -> queries.assigned(read, first, randomUUID())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> queries.assigned(read, second, site)));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> queries.current(read, first, site)));
        var opener = new Proof(source, Action.OPEN, site, first, first, List.of(manager), revoked);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(s -> {
            assertEquals(desk, queries.assigned(read, first, site));
            shifts.open(opener, first, site, randomUUID(), desk.shift(), desk.assignment());
        }));
        assertEquals(desk, preview.execute(s -> queries.assigned(read, first, site)));
        var openings = new JdbcCashierOpenings(source, "TEST");
        var waiting = preview.execute(s -> openings.current(opener, first, site));
        assertFalse(waiting.open());
        assertEquals(assigned.shift(), waiting.shift());
        assertEquals(assigned.assignment(), waiting.assignment());
        var wrongHistory = new Proof(source, Action.OPEN, site, first, first, List.of(randomUUID()), revoked);
        assertThrows(SecurityException.class, () -> preview.execute(s -> openings.current(wrongHistory, first, site)));
        assertThrows(SecurityException.class, () -> preview.execute(s -> openings.current(opener, first, randomUUID())));
        assertThrows(SecurityException.class, () -> preview.execute(s -> openings.current(opener, second, site)));
        assertThrows(SecurityException.class, () -> preview.executeWithoutResult(s -> {
            openings.current(opener, first, site);
            revoked.set(true);
        }));
        revoked.set(false);
        var openKey = randomUUID();
        // Unknown response is not permission to submit. Even a writable transaction must not open the shift.
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> shifts.recoverOpening(opener, first, site,
                openKey, assigned.shift(), assigned.assignment())));
        assertEquals(desk, preview.execute(s -> queries.assigned(read, first, site)));
        tx.executeWithoutResult(s -> {
            shifts.open(opener, first, site, openKey, assigned.shift(), assigned.assignment());
            assertThrows(IllegalStateException.class, () -> queries.current(read, first, site));
            assertThrows(IllegalStateException.class, () -> shifts.recoverOpening(opener, first, site,
                    openKey, assigned.shift(), assigned.assignment()));
            s.setRollbackOnly();
        });
        assertEquals(desk, preview.execute(s -> queries.assigned(read, first, site)));
        var opened = tx.execute(s -> shifts.open(opener, first, site, openKey, assigned.shift(), assigned.assignment()));
        assertEquals(State.OPEN, opened.shift().state());
        var recovered = preview.execute(s -> openings.receipt(opener, first, site, openKey,
                assigned.shift(), assigned.assignment()));
        assertEquals(recovered, tx.execute(s -> openings.confirm(opener, first, site, openKey,
                assigned.shift(), assigned.assignment())));
        assertEquals(opened.recordedAt(), recovered.recordedAt());
        var currentDesk = preview.execute(s -> openings.current(opener, first, site));
        assertTrue(currentDesk.open());
        assertEquals(recovered.shift(), currentDesk.shift());
        assertEquals(recovered.assignment(), currentDesk.assignment());
        assertEquals(opened, tx.execute(s -> shifts.open(opener, first, site, openKey,
                assigned.shift(), assigned.assignment())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> queries.assigned(read, first, site)));
        assertEquals(opened, preview.execute(s -> shifts.recoverOpening(opener, first, site, openKey,
                assigned.shift(), assigned.assignment())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverOpening(opener, first, site,
                randomUUID(), assigned.shift(), assigned.assignment())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverOpening(opener, first, site,
                openKey, opened.shift().shift(), assigned.assignment())));
        assertThrows(SecurityException.class, () -> preview.execute(s -> shifts.recoverOpening(opener, second, site,
                openKey, assigned.shift(), assigned.assignment())));
        assertThrows(SecurityException.class, () -> preview.execute(s -> shifts.recoverOpening(opener, first, randomUUID(),
                openKey, assigned.shift(), assigned.assignment())));
        assertThrows(SecurityException.class, () -> preview.executeWithoutResult(s -> {
            shifts.recoverOpening(opener, first, site, openKey, assigned.shift(), assigned.assignment());
            revoked.set(true);
        }));
        revoked.set(false);
        var before = opened.shift();
        var finder = new JdbcCourierRemittanceSelections(source, "TEST", new JdbcCourierRemittanceSubmissions(
                source, (proof, owner, shipment, attempt, obligation) -> fail("Unexpected delivery lookup"),
                "TEST", "SIMULATED_VND_1"));
        var lost = new AtomicBoolean();
        RemittanceAccess submitAccess = (resource, audience, actor, station, permission) -> {
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
            if (lost.get() || !site.equals(station) || !courier.equals(actor)
                    || audience != RemittanceAccess.Audience.COURIER) throw new SecurityException();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (lost.get()) throw new SecurityException();
                }
            });
        };
        var oldChoice = new Choice(before.shift(), before.assignment());
        var firstPage = preview.execute(s -> finder.select(submitAccess, courier, site, Optional.empty(), Optional.empty()));
        assertEquals(List.of(oldChoice), firstPage.shifts().stream().map(row -> row.choice()).toList());
        assertTrue(firstPage.collectionIds().isEmpty());
        assertThrows(SecurityException.class, () -> preview.executeWithoutResult(s -> {
            finder.select(submitAccess, courier, site, Optional.empty(), Optional.empty());
            lost.set(true);
        }));
        assertThrows(SecurityException.class, () -> preview.execute(s ->
                finder.select(submitAccess, courier, site, Optional.of(oldChoice), Optional.empty())));
        lost.set(false);
        assertThrows(SecurityException.class, () -> preview.execute(s ->
                finder.select(submitAccess, courier, randomUUID(), Optional.empty(), Optional.empty())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                finder.select(submitAccess, courier, site, Optional.empty(), Optional.of(randomUUID()))));
        var replace = new Proof(source, Action.REASSIGN, site, manager, second, List.of(manager), revoked);
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> shifts.reassign(replace, manager, site, second,
                randomUUID(), assigned.shift(), assigned.assignment(), "STAFF_CHANGE")));
        var changeKey = randomUUID();
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> shifts.recoverReassignment(replace, manager,
                site, second, changeKey, before.shift(), before.assignment(), "STAFF_CHANGE")));
        tx.executeWithoutResult(s -> {
            shifts.reassign(replace, manager, site, second, changeKey,
                    before.shift(), before.assignment(), "STAFF_CHANGE");
            assertThrows(IllegalStateException.class, () -> queries.assigned(read, second, site));
            assertThrows(IllegalStateException.class, () -> shifts.recoverReassignment(replace, manager, site,
                    second, changeKey, before.shift(), before.assignment(), "STAFF_CHANGE"));
            s.setRollbackOnly();
        });
        var changed = tx.execute(s -> shifts.reassign(replace, manager, site, second, changeKey,
                before.shift(), before.assignment(), "STAFF_CHANGE"));
        var next = changed.shift();
        var directory = new JdbcCashierShiftDirectory(source, "TEST");
        var access19 = managerAccess(source, site);
        var shiftPage = preview.execute(s -> directory.list(access19, site, Optional.empty()));
        var shiftRow = shiftPage.rows().stream().filter(r -> r.shift().equals(next.shift())).findFirst().orElseThrow();
        assertTrue(shiftRow.replaceable());
        assertEquals(second, shiftRow.cashierId());
        var history = preview.execute(s -> directory.history(access19, site, next.shift()));
        assertEquals(List.of("ASSIGN", "OPEN", "REASSIGN"), history.stream().map(r -> r.action()).toList());
        assertEquals(first, history.getFirst().cashierId());
        assertEquals("STAFF_CHANGE", history.getLast().reason());
        assertThrows(SecurityException.class, () -> preview.execute(s ->
                directory.list(access19, randomUUID(), Optional.empty())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                directory.history(access19, site, before.shift())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                directory.list(access19, site, Optional.of(randomUUID()))));
        var replacement = new CashierAssignments.Replace(before.shift(), before.assignment(), "STAFF_CHANGE");
        var revised = new CashierAssignments.Receipt(next.shift(), next.assignment(), changed.recordedAt());
        assertEquals(revised, preview.execute(s ->
                operations.receipt(replace, manager, site, second, changeKey, replacement)));
        assertEquals(revised, tx.execute(s ->
                operations.confirm(replace, manager, site, second, changeKey, replacement)));
        assertEquals(initial, preview.execute(s -> operations.receipt(assign, manager, site, first, key, initialPlan)));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> operations.receipt(replace, manager,
                site, second, changeKey, new CashierAssignments.Replace(before.shift(), before.assignment(), "OTHER"))));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> openings.current(opener, first, site)));
        assertTrue(preview.execute(s -> finder.select(submitAccess, courier, site, Optional.empty(), Optional.empty()))
                .shifts().isEmpty());
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                finder.select(submitAccess, courier, site, Optional.of(oldChoice), Optional.empty())));
        assertEquals(changed, preview.execute(s -> shifts.recoverReassignment(replace, manager, site, second,
                changeKey, before.shift(), before.assignment(), "STAFF_CHANGE")));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverReassignment(replace,
                manager, site, second, key, before.shift(), before.assignment(), "STAFF_CHANGE")));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverReassignment(replace,
                manager, site, second, changeKey, before.shift(), before.assignment(), "OTHER")));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverReassignment(replace,
                manager, site, second, changeKey, before.shift(), next.assignment(), "STAFF_CHANGE")));
        assertThrows(SecurityException.class, () -> preview.executeWithoutResult(s -> {
            shifts.recoverReassignment(replace, manager, site, second, changeKey,
                    before.shift(), before.assignment(), "STAFF_CHANGE");
            revoked.set(true);
        }));
        revoked.set(false);
        assertEquals(State.ASSIGNED, next.state());
        assertEquals(2, next.assignment().version());
        assertEquals(next.assignment(), preview.execute(s -> queries.assigned(read, second, site)).assignment());
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> shifts.recoverOpening(opener, first, site,
                openKey, assigned.shift(), next.assignment())));
        // Old receipt remains recoverable by its authorized actor. It never grants access to the new desk.
        assertEquals(opened, preview.execute(s -> shifts.recoverOpening(opener, first, site, openKey,
                assigned.shift(), assigned.assignment())));
        assertThrows(IllegalStateException.class, () -> preview.execute(s -> queries.assigned(read, first, site)));
        assertEquals(next.assignment(), preview.execute(s -> queries.assigned(read, second, site)).assignment());
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> shifts.reassign(replace, manager, site, second,
                changeKey, before.shift(), before.assignment(), "OTHER")));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.forJournal(read, first, site,
                before.shift(), before.assignment())));
        assertThrows(IllegalStateException.class, () -> tx.execute(s -> store.forJournal(read, second, site,
                next.shift(), next.assignment())));
        var incomplete = new Proof(source, Action.OPEN, site, second, second, List.of(manager), revoked);
        assertThrows(SecurityException.class, () -> tx.execute(s -> shifts.open(incomplete, second, site, randomUUID(),
                next.shift(), next.assignment())));
        var qualified = new Proof(source, Action.OPEN, site, second, second, List.of(manager, manager), revoked);
        var current = tx.execute(s -> shifts.open(qualified, second, site, randomUUID(),
                next.shift(), next.assignment())).shift();
        assertEquals(current, tx.execute(s -> store.forJournal(read, second, site,
                current.shift(), current.assignment())));
        assertEquals(original, tx.execute(s -> shifts.assign(assign, manager, site, first, key, start, end)));
        assertEquals(original, preview.execute(s ->
                shifts.recoverAssignment(assign, manager, site, first, key, start, end)));
        assertEquals(changed, preview.execute(s -> shifts.recoverReassignment(replace, manager, site, second,
                changeKey, before.shift(), before.assignment(), "STAFF_CHANGE")));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM finance.cod_cashier_shift_revision WHERE station_id=?",
                Integer.class, site));
        assertThrows(IllegalStateException.class, () -> preview.execute(s ->
                finder.select(submitAccess, courier, site, Optional.of(oldChoice), Optional.empty())));
        verifyCounting(source, tx, jdbc, shifts, current, manager, courier, collection);
        // Multiple eligible desks must be offered explicitly, never merged or silently reduced to the first.
        var expected = new java.util.HashSet<Choice>();
        for (int index = 0; index <= CourierRemittanceSelections.PAGE_SIZE; index++) {
            var cashier = randomUUID();
            var authorized = new Proof(source, Action.ASSIGN, site, manager, cashier, List.of(), revoked);
            var plan = tx.execute(s -> shifts.assign(authorized, manager, site, cashier, randomUUID(), start, end)).shift();
            var opening = new Proof(source, Action.OPEN, site, cashier, cashier, List.of(manager), revoked);
            var ready = tx.execute(s -> shifts.open(opening, cashier, site, randomUUID(), plan.shift(), plan.assignment())).shift();
            assertTrue(expected.add(new Choice(ready.shift(), ready.assignment())));
        }
        var page = preview.execute(s -> finder.select(submitAccess, courier, site, Optional.empty(), Optional.empty()));
        assertEquals(CourierRemittanceSelections.PAGE_SIZE, page.shifts().size());
        assertEquals(page.shifts().getLast().choice().shift().id(), page.next().orElseThrow());
        var rest = preview.execute(s -> finder.select(submitAccess, courier, site, Optional.empty(), page.next()));
        assertTrue(rest.next().isEmpty());
        assertTrue(page.collectionIds().isEmpty() && rest.collectionIds().isEmpty());
        var seen = new java.util.HashSet<Choice>();
        for (var chunk : List.of(page, rest))
            for (var row : chunk.shifts()) assertTrue(seen.add(row.choice()));
        assertEquals(expected, seen);
        assertEquals(1, rest.shifts().size());
    }

    private static com.elogistic.backend.finance.api.CashierShiftDirectory.Access managerAccess(
            DataSource source, UUID station) {
        return (resource, site) -> {
            if (!station.equals(site) || resource != TransactionSynchronizationManager.getResource(source))
                throw new SecurityException();
        };
    }

    private static void verifyCounting(DataSource source, TransactionTemplate tx, JdbcTemplate jdbc,
                                       JdbcCashierShiftCommands shifts, CashierShift current,
                                       UUID manager, UUID courier, UUID collection) throws Exception {
        var site = current.stationId();
        var cashier = current.cashierId();
        var managers = List.of(manager, manager);
        var authority = countProof(source, site, cashier, managers);
        var writer = new JdbcRemittancePostings(source, "TEST", "SIMULATED_VND_1", shifts.openings());
        var original = RemittancePostingPostgresCases.read(jdbc, collection, courier);
        JdbcRemittancePostings.CollectionProof receipt = (resource, actor, id) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals(courier, actor);
            assertEquals(collection, id);
            return original;
        };
        RemittanceAccess access = (resource, audience, actor, station, permission) -> {
            assertSame(resource, TransactionSynchronizationManager.getResource(source));
            assertEquals(site, station);
            assertEquals(audience == RemittanceAccess.Audience.COURIER ? courier : cashier, actor);
        };
        var selection = tx.execute(s -> writer.preview(access, receipt, courier, site, current.shift(),
                current.assignment(), List.of(collection)));
        var declarations = List.of(new Declaration(collection, 125000));
        var posted = new CountDownLatch(1);
        var entered = new CountDownLatch(1);
        var replacement = randomUUID();
        var change = new Proof(source, Action.REASSIGN, site, manager, replacement, managers, new AtomicBoolean());
        UUID request;
        try (var worker = Executors.newSingleThreadExecutor()) {
            var competing = worker.submit(() -> {
                assertTrue(posted.await(10, TimeUnit.SECONDS));
                return assertThrows(IllegalArgumentException.class, () -> tx.execute(s -> {
                    entered.countDown();
                    return shifts.reassign(change, manager, site, replacement, randomUUID(),
                            current.shift(), current.assignment(), "STAFF_CHANGE");
                }));
            });
            request = tx.execute(s -> {
                var id = writer.submit(access, receipt, courier, randomUUID(), selection, declarations);
                posted.countDown();
                try {
                    assertTrue(entered.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                return id;
            });
            assertEquals("COD_SHIFT_BINDING_INVALID", competing.get(15, TimeUnit.SECONDS).getMessage());
        }
        var directory = new JdbcCashierShiftDirectory(source, "TEST");
        var page = tx.execute(s -> directory.list(managerAccess(source, site), site, Optional.empty()));
        assertFalse(page.rows().stream().filter(r -> r.shift().equals(current.shift()))
                .findFirst().orElseThrow().replaceable());
        var pendingDesk = new CashierRemittanceReads.Desk(site,current.shift(),current.assignment(),
                current.start(),current.end());
        RemittanceHolders.People people = (resource,station,submitter,assigned) -> {
            assertSame(TransactionSynchronizationManager.getResource(source),resource);
            assertEquals(site,station);
            assertEquals(courier,submitter);
            assertEquals(cashier,assigned);
        };
        var holderClose = new JdbcRemittanceClosures(source,"TEST",shifts.openings(),(action,user,station,grants)->{
            assertEquals(RemittanceAccess.Action.CLOSE,action);
            assertEquals(cashier,user);
            assertEquals(site,station);
            assertSame(access,grants);
            return people;
        });
        var holder = new Statement(current.shift(),current.assignment(),request,collection,Holder.COURIER);
        var mobile = JdbcRemittanceHolders.courier(source);
        var web = JdbcRemittanceHolders.cashier(source);
        var originalKey = randomUUID();
        var proof = tx.execute(s -> mobile.declare(access,people,courier,site,originalKey,holder));
        assertThrows(IllegalStateException.class,()->tx.execute(s->
                holderClose.reviewPosted(access,receipt,cashier,pendingDesk)));
        var cashierProof = tx.execute(s->web.declare(access,people,cashier,site,randomUUID(),holder));
        var waiting = tx.execute(s -> holderClose.reviewPosted(access,receipt,cashier,pendingDesk));
        assertEquals(1,waiting.pending().size());
        assertEquals(Holder.COURIER,waiting.pending().getFirst().holder());
        assertEquals(125000L,waiting.totals().pendingVnd());
        assertEquals(0,waiting.totals().acceptedVnd());
        tx.executeWithoutResult(s -> {
            holderClose.confirmReviewed(access,receipt,cashier,pendingDesk,randomUUID(),waiting.fingerprint());
            assertEquals(cashierProof.receiptId(),jdbc.queryForObject("""
                    SELECT holder_proof_id FROM finance.cod_shift_close_item
                    WHERE request_id=? AND collection_id=? AND holder='COURIER' AND count_receipt_id IS NULL
                    """,UUID.class,request,collection));
            s.setRollbackOnly();
        });
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM finance.cod_shift_close_item WHERE request_id=?",
                Integer.class,request));
        var counts = List.of(new Observed(collection, 125000, List.of(
                new NoteCount(100000, 1), new NoteCount(20000, 1), new NoteCount(5000, 1))));
        var key = randomUUID();
        var journal = new com.elogistic.backend.workflow.internal.web.CashierJournalPostgresCases(
                source, JdbcCashierRemittanceReads.testJournal(source), cashier, site, request, courier);
        journal.assertOpen(null);
        var unverified = noSubmitterProof(authority);
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writer.pendingCount(access, cashier, site, request, unverified)));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writer.count(access, unverified, receipt, cashier, site, request, key, counts)));
        var partial = countProof(source, site, cashier, List.of(manager));
        assertThrows(SecurityException.class, () -> tx.execute(s ->
                writer.count(access, partial, receipt, cashier, site, request, key, counts)));
        var revoked = new AtomicBoolean();
        var late = new Proof(source, Action.COUNT, site, cashier, cashier, managers, revoked);
        assertThrows(SecurityException.class, () -> tx.executeWithoutResult(s -> {
            assertNotNull(writer.count(access, late, receipt, cashier, site, request, key, counts));
            revoked.set(true);
        }));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        var count = tx.execute(s -> writer.count(access, authority, receipt, cashier, site, request, key, counts));
        assertNotNull(count);
        journal.assertOpen(count);
        assertEquals(count, tx.execute(s -> writer.count(access, null, receipt, cashier, site, request, key, counts)));
        assertThrows(IllegalArgumentException.class, () -> tx.execute(s ->
                shifts.reassign(change, manager, site, replacement, randomUUID(),
                        current.shift(), current.assignment(), "STAFF_CHANGE")));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM finance.cod_count_receipt WHERE request_id=?",
                Integer.class, request));
        var scope = new CashierCountReview.Scope(new Reference(request, 1), current.shift(), current.assignment(),
                site, courier);
        var summary = CashierShiftSummary.prepare(current,
                List.of(new CashierCountReview.Outstanding(scope, original, 0, 125000)),
                List.of(new CashierShiftSummary.Item(scope, collection,
                        new CashierShiftSummary.Counted(new Reference(count, 1), cashier, 125000, 125000, Optional.empty()))));
        var closure = new JdbcRemittanceClosures(source, "TEST", shifts.openings());
        var closingKey = randomUUID();
        var target = new CashierRemittanceReads.Desk(site, current.shift(), current.assignment(), current.start(), current.end());
        var review = tx.execute(s -> closure.reviewBinding(closure.review(access, receipt, cashier, target,
                null, Map.of(), Map.of())));
        assertEquals(125000, review.totals().acceptedVnd());
        assertThrows(IllegalStateException.class,()->tx.execute(s ->
                holderClose.confirmReviewed(access,receipt,cashier,pendingDesk,randomUUID(),waiting.fingerprint())));
        var fingerprint = review.fingerprint();
        var mismatch = "x" + fingerprint.substring(1);
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                closure.lookupReviewed(access, cashier, target, closingKey, fingerprint)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                closure.confirmReviewed(access, receipt, cashier, target, closingKey, mismatch)));
        tx.executeWithoutResult(s -> {
            var closedDesk = closure.confirmReviewed(access, receipt, cashier, target, closingKey, fingerprint);
            assertEquals(current.shift().version() + 1, closedDesk.shift().version());
            assertThrows(IllegalStateException.class, () ->
                    closure.lookupReviewed(access, cashier, target, closingKey, fingerprint));
            s.setRollbackOnly();
        });
        var closed = tx.execute(s -> closure.close(access, receipt, null, cashier, closingKey, summary, Map.of()));
        journal.assertClosed();
        var desk = new CashierRemittanceReads.Desk(site, closed, current.assignment(), current.start(), current.end());
        var historical = new JdbcCashierRemittanceReads(source, "TEST");
        var read = new TransactionTemplate(new DataSourceTransactionManager(source));
        read.setReadOnly(true);
        RemittanceAccess reader = (resource, audience, actor, station, permission) -> {
            assertEquals(RemittanceAccess.Permission.COD_CASHIER_READ, permission);
            assertEquals(RemittanceAccess.Audience.FINANCE, audience);
            assertSame(TransactionSynchronizationManager.getResource(source), resource);
        };
        var before = new CashierRemittanceReads.Desk(site, current.shift(), current.assignment(), current.start(), current.end());
        assertEquals(desk, read.execute(s -> historical.recoverClosing(reader, cashier, before, closingKey)));
        assertEquals(desk, read.execute(s -> closure.lookupReviewed(reader, cashier, before, closingKey, fingerprint)));
        assertEquals(desk, tx.execute(s -> closure.confirmReviewed(access, receipt, cashier, target, closingKey, fingerprint)));
        assertThrows(IllegalStateException.class, () -> read.execute(s ->
                closure.lookupReviewed(reader, cashier, before, closingKey, mismatch)));
        assertThrows(IllegalStateException.class, () -> tx.execute(s ->
                closure.confirmReviewed(access, receipt, cashier, target, closingKey, mismatch)));
        assertThrows(IllegalStateException.class, () -> read.execute(s ->
                historical.recoverClosing(reader, manager, before, closingKey)));
        var result = read.execute(s -> historical.history(reader, cashier, desk, Optional.empty(),
                CashierRemittanceReads.Filter.MATCHED, Optional.empty(), 10));
        assertEquals(desk, result.desk());
        assertEquals(new CashierRemittanceReads.Totals(1, 0, 0, 125000, 125000, 0, 125000, 125000, 0, 0),
                result.totals());
        assertEquals(count, result.requests().getFirst().count().orElseThrow().receiptId());
        assertEquals(proof,tx.execute(s -> mobile.receipt(access,people,courier,site,originalKey,holder)));
        assertThrows(IllegalStateException.class, () -> read.execute(s -> historical.history(reader, manager, desk,
                Optional.empty(), CashierRemittanceReads.Filter.ALL, Optional.empty(), 10)));
    }
}
