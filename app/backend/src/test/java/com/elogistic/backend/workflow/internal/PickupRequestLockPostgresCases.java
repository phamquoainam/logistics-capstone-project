package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupAssignmentHistory;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.elogistic.backend.workflow.internal.PickupRequestLock.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

/** Uses only independent runtime connections to the owned Task C database. No business row fixtures. */
public final class PickupRequestLockPostgresCases {
    private final DataSource source;
    private final JdbcTemplate probe;
    private final TransactionTemplate transaction;
    private final JdbcTemplate sql;
    private final UUID request = UUID.randomUUID();

    public PickupRequestLockPostgresCases(Database db) {
        source = new DriverManagerDataSource(db.url(), db.runtime(), db.runtimePassword());
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        sql = new JdbcTemplate(source);
        probe = new JdbcTemplate(new DriverManagerDataSource(db.url(), db.runtime(), db.runtimePassword()));
    }

    private Object resource() { return TransactionSynchronizationManager.getResource(source); }

    /** Independent implementation of the Orders key, from a second physical transaction. */
    private boolean available(UUID id, boolean shared) {
        String function = shared ? "pg_try_advisory_xact_lock_shared" : "pg_try_advisory_xact_lock";
        return Boolean.TRUE.equals(probe.queryForObject(
                "SELECT pg_catalog." + function + "(pg_catalog.hashtextextended(?::text,0))",
                Boolean.class, "orders.pickup_request_revision/v1:" + id));
    }

    public void serializesChangesAndReleasesAfterCommit() throws Exception {
        var blocked = new CompletableFuture<Integer>();
        var released = new CompletableFuture<UUID>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            transaction.executeWithoutResult(status -> {
                PickupRequestLock.acquire(source, resource(), request, CHANGE);
                assertFalse(available(request, false));
                assertFalse(available(request, true));
                assertTrue(available(UUID.randomUUID(), false));
                executor.execute(() -> {
                    try {
                        transaction.executeWithoutResult(second -> {
                            blocked.complete(sql.queryForObject("SELECT pg_backend_pid()", Integer.class));
                            PickupRequestLock.acquire(source, resource(), request, CHANGE);
                            assertEquals(request, sql.queryForObject("SELECT ?::uuid", UUID.class, request));
                        });
                        released.complete(request);
                    } catch (RuntimeException | AssertionError failure) {
                        blocked.completeExceptionally(failure);
                        released.completeExceptionally(failure);
                    }
                });
                int pid = blocked.orTimeout(4, TimeUnit.SECONDS).join();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!Boolean.TRUE.equals(sql.queryForObject(
                        "SELECT pg_backend_pid() = ANY(pg_catalog.pg_blocking_pids(?))", Boolean.class, pid))) {
                    if (System.nanoTime() > deadline) fail("Expected a blocked PostgreSQL writer");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
                assertFalse(released.isDone());
            });
            assertEquals(request, released.get(5, TimeUnit.SECONDS));
        }
        assertTrue(available(request, false));
    }

    public void sharesReadsAndDeniesUpgrades() {
        transaction.executeWithoutResult(status -> {
            var view = PickupRequestLock.acquire(source, resource(), request, READ);
            view.requireCurrent(resource(), request, READ);
            assertTrue(available(request, true));
            assertFalse(available(request, false));
            assertThrows(IllegalStateException.class, () -> view.requireCurrent(resource(), request, CHANGE));
            var rejected = assertThrows(IllegalStateException.class,
                    () -> PickupRequestLock.acquire(source, resource(), request, CHANGE));
            assertEquals("PICKUP_LOCK_UPGRADE_DENIED", rejected.getMessage());
        });
        assertTrue(available(request, false));
    }

    public void rejectsWrongContextAndIsolation() {
        assertThrows(IllegalStateException.class, () -> PickupRequestLock.acquire(source, null, request, CHANGE));
        var expired = new AtomicReference<PickupRequestLock>();
        transaction.executeWithoutResult(status -> {
            Object current = resource();
            assertThrows(IllegalStateException.class, () -> PickupRequestLock.acquire(source, new Object(), request, CHANGE));
            var view = PickupRequestLock.acquire(source, current, request, CHANGE);
            expired.set(view);
            assertThrows(IllegalStateException.class, () -> view.requireCurrent(current, UUID.randomUUID(), CHANGE));
            assertThrows(IllegalStateException.class, () -> view.requireCurrent(new Object(), request, CHANGE));
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                    () -> view.requireCurrent(current, request, CHANGE))).orTimeout(3, TimeUnit.SECONDS).join();
        });
        transaction.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () -> expired.get().requireCurrent(resource(), request, READ)));
        transaction.setReadOnly(true);
        transaction.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () -> PickupRequestLock.acquire(source, resource(), request, CHANGE)));
        transaction.setReadOnly(false);
        transaction.setIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        transaction.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () -> PickupRequestLock.acquire(source, resource(), request, CHANGE)));
    }

    /** An unbound lookup exercises actual V89 reads. It cannot authorize sender changes or create a baseline. */
    public void missingHistoryCannotAuthorizeChanges() {
        var shipment = UUID.randomUUID();
        var site = new Ref(UUID.randomUUID(), 1);
        var slot = new Slot(new Ref(UUID.randomUUID(), 1), java.time.Instant.EPOCH,
                java.time.Instant.EPOCH.plusSeconds(60), java.time.ZoneOffset.UTC);
        var input = new Snapshot(new Ref(request, 1), new Booking(new Ref(UUID.randomUUID(), 1),
                UUID.randomUUID(), shipment), new Ref(UUID.randomUUID(), 1), site, slot,
                java.util.List.of(new Binding(UUID.randomUUID(), shipment)));
        var locator = new Current(input, input.booking(), input.parcels());
        var policy = new AtomicReference<>(java.util.Optional.of("isolated"));
        var factory = new JdbcPickupAssignmentHistory(source, "TEST", policy::get);
        assertThrows(IllegalStateException.class,
                () -> new JdbcPickupAssignmentHistory(source, "PRODUCTION", policy::get));
        assertThrows(IllegalStateException.class, () -> factory.bind(locator, ignored -> resource()));
        transaction.executeWithoutResult(status -> {
            var shared = PickupRequestLock.acquire(source, resource(), request, READ);
            assertThrows(IllegalStateException.class, () -> shared.history(factory, locator));
        });
        PickupAssignmentHistory.Access admitted = (physical, current) -> {
            assertSame(resource(), physical);
            assertEquals(input, current);
        };
        var expired = new AtomicReference<PickupAssignmentHistory>();
        transaction.executeWithoutResult(status -> {
            var locked = PickupRequestLock.acquire(source, resource(), request, CHANGE);
            assertThrows(IllegalStateException.class, () -> locked.history(new JdbcPickupAssignmentHistory(
                    source, "TEST", java.util.Optional::empty), locator));
            var history = locked.history(factory, locator);
            expired.set(history);
            assertEquals(PickupAssignmentHistory.History.UNAVAILABLE, history.read(admitted, input).history());
            assertThrows(IllegalStateException.class, () -> history.read((physical, current) -> {
                throw new IllegalStateException("DENIED");
            }, input));
        });
        transaction.executeWithoutResult(status ->
                assertThrows(IllegalStateException.class, () -> expired.get().read(admitted, input)));
        var changed = assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            var locked = PickupRequestLock.acquire(source, resource(), request, CHANGE);
            var history = locked.history(factory, locator);
            assertEquals(PickupAssignmentHistory.History.UNAVAILABLE, history.read(admitted, input).history());
            policy.set(java.util.Optional.empty());
        }));
        assertEquals("PICKUP_HISTORY_UNAVAILABLE", changed.getMessage());
        assertEquals(0, probe.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE request_id=?",
                Integer.class, request));
    }

    public void checksRollbackAndSavepointLoss() {
        transaction.executeWithoutResult(status -> {
            PickupRequestLock.acquire(source, resource(), request, CHANGE);
            assertFalse(available(request, false));
            status.setRollbackOnly();
        });
        assertTrue(available(request, false));
        var loss = assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            var savepoint = status.createSavepoint();
            PickupRequestLock.acquire(source, resource(), request, CHANGE);
            assertFalse(available(request, false));
            status.rollbackToSavepoint(savepoint);
            assertTrue(available(request, false));
        }));
        assertEquals("PICKUP_REQUEST_LOCK_UNAVAILABLE", loss.getMessage());
        assertTrue(available(request, false));
    }
}
