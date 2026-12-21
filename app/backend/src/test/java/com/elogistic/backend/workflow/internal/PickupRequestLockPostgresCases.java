package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCourierSchedule;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTeamReads;
import com.elogistic.backend.dispatch.internal.domain.PickupTeamRoster;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CourierPickupReads.NotFound;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCarrierNetworkReads;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPickupRequestReads;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Missing;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Availability;
import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;
import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCollection;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupAssignments;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupAssignmentHistory;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    /** Lock protocol only. Synthetic caller, no business data, IAM rows or actual availability issued. */
    public void scheduleLocksBeforeObservingCapacity() {
        var courier = UUID.randomUUID();
        var shipment = UUID.randomUUID();
        var station = new Ref(UUID.randomUUID(), 1);
        var slot = new Slot(new Ref(UUID.randomUUID(), 1), java.time.Instant.EPOCH,
                java.time.Instant.EPOCH.plusSeconds(60), java.time.ZoneOffset.UTC);
        var selected = new Snapshot(new Ref(request, 1), new Booking(new Ref(UUID.randomUUID(), 1),
                UUID.randomUUID(), shipment), new Ref(UUID.randomUUID(), 1), station, slot,
                java.util.List.of(new Binding(UUID.randomUUID(), shipment)));
        var choice = new Choice(UUID.randomUUID(), station.id(), courier, selected);
        var roster = new AtomicReference<java.util.Optional<PickupCourierSchedule.Roster>>(java.util.Optional.empty());
        var gate = new JdbcPickupCourierSchedule(source, "TEST", new PickupCourierSchedule() {
            public java.util.Optional<Roster> currentRoster() { return roster.get(); }
        });
        var orders = new JdbcPickupRequestReads(source, "TEST", () -> java.util.Optional.of("isolated"));
        Runnable denied = () -> {
            assertFalse(courierLockAvailable(courier));
            throw new ScopeChanged();
        };
        transaction.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () -> gate.current(resource(), choice, orders, denied));
            PickupRequestLock.acquire(source, resource(), request, CHANGE);
            assertThrows(IllegalStateException.class, () -> gate.current(resource(), choice, orders, denied));
            assertTrue(courierLockAvailable(courier));
            sql.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?::text,0))",
                    row -> {}, "merchant.pickup_slot_revision/v1:" + slot.ref().id());
            assertThrows(IllegalStateException.class, () -> gate.current(resource(), choice, orders, denied));
            assertFalse(courierLockAvailable(courier));
            assertTrue(courierLockAvailable(UUID.randomUUID()));
            roster.set(java.util.Optional.of(new PickupCourierSchedule.Roster("TEST", 1,
                    java.util.List.of(new PickupCourierSchedule.Shift(courier, station, slot, 1)))));
            assertThrows(ScopeChanged.class, () -> gate.current(resource(), choice, orders, denied));
            // Even with zero previous assignments, run the real Orders projection and its scoped
            // checks. An empty operator roster must still deny the new choice.
            roster.set(java.util.Optional.of(new PickupCourierSchedule.Roster("TEST", 2, java.util.List.of())));
            var checks = new java.util.concurrent.atomic.AtomicInteger();
            var missing = assertThrows(IllegalStateException.class,
                    () -> gate.current(resource(), choice, orders, () -> {
                        assertFalse(courierLockAvailable(courier));
                        checks.incrementAndGet();
                    }));
            assertEquals("PICKUP_SCHEDULE_UNAVAILABLE", missing.getMessage());
            assertTrue(checks.get() >= 4);
            status.setRollbackOnly();
        });
        assertTrue(courierLockAvailable(courier));
        assertTrue(available(request, false));
        teamReadSharesCapacityLocks(station, courier);
    }

    /** The team projection and Dispatcher must serialize on the same Courier keys, even on an empty day.
     * Admission is synthetic. Both the Dispatch and Orders reads use the runtime role. */
    private void teamReadSharesCapacityLocks(Ref station, UUID courier) {
        var other = UUID.randomUUID();
        var actor = UUID.randomUUID();
        var session = UUID.randomUUID();
        var leader = new DeliveryAssignments.CourierAccess() {
            public UUID accountId() { return actor; }
            public UUID sessionId() { return session; }
            public long securityVersion() { return 1; }
            public UUID requestId() { return request; }
            public void requireCurrent(Object physical) { assertSame(resource(), physical); }
        };
        var now = probe.queryForObject("SELECT clock_timestamp()", java.sql.Timestamp.class).toInstant();
        var shift = new PickupTeamRoster.Shift("TEAM", station, actor, List.of(courier, other),
                now.minusSeconds(300), now.plusSeconds(300));
        var roster = new AtomicReference<>(new PickupTeamRoster("TEST", 1, List.of(shift)));
        var policy = new AtomicReference<>("isolated");
        var orders = new JdbcPickupRequestReads(source, "TEST", () -> Optional.of(policy.get()));
        var reads = new JdbcPickupTeamReads(source, "TEST", roster::get, (access, physical, site, members) -> {
            assertSame(leader, access);
            assertSame(resource(), physical);
            assertEquals(station, site);
            assertEquals(shift.members(), members);
            return Map.of(courier, "Courier A", other, "Courier B");
        }, orders);
        var partial = new JdbcPickupTeamReads(source, "TEST", roster::get,
                (access, physical, site, members) -> Map.of(courier, "Courier A"), orders);
        assertThrows(ScopeChanged.class, () -> reads.current(leader, station.id()));
        assertThrows(ScopeChanged.class, () -> transaction.execute(s -> reads.current(leader, UUID.randomUUID())));
        assertThrows(ScopeChanged.class, () -> transaction.execute(s -> partial.current(leader, station.id())));

        Runnable inspect = () -> {
            var view = reads.current(leader, station.id());
            assertEquals("TEAM", view.teamCode());
            assertEquals(2, view.members().size());
            assertTrue(view.members().stream().allMatch(m -> m.tasks().isEmpty()));
            assertFalse(courierLockAvailable(courier));
            assertFalse(courierLockAvailable(other));
            assertTrue(courierLockAvailable(UUID.randomUUID()));
        };
        Runnable released = () -> {
            assertTrue(courierLockAvailable(courier));
            assertTrue(courierLockAvailable(other));
        };
        transaction.executeWithoutResult(s -> inspect.run());
        released.run();
        assertThrows(ScopeChanged.class, () -> transaction.executeWithoutResult(s -> {
            inspect.run();
            roster.set(new PickupTeamRoster("TEST", 2, List.of(shift)));
        }));
        assertEquals(2, roster.get().version());
        released.run();
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(s -> {
            inspect.run();
            policy.set("changed");
        }));
        assertEquals("changed", policy.get());
        released.run();
    }

    private boolean courierLockAvailable(UUID courier) {
        return Boolean.TRUE.equals(probe.queryForObject(
                "SELECT pg_catalog.pg_try_advisory_xact_lock(pg_catalog.hashtextextended(?::text,0))",
                Boolean.class, "dispatch.pickup_courier/v1:" + courier));
    }

    public void stationDeniesBeforeOrders() {
        var actor = UUID.randomUUID();
        var session = UUID.randomUUID();
        var trace = UUID.randomUUID();
        var site = new Ref(UUID.randomUUID(), 1);
        var assignment = new Ref(UUID.randomUUID(), 1);
        var selected = new Ref(request, 2);
        var key = UUID.randomUUID();
        var courier = UUID.randomUUID();
        // Synthetic caller only. No grant, session, Booking or assignment is inserted.
        class Caller implements LinehaulHandover.OpsAccess, DeliveryAssignments.CourierAccess {
            public UUID accountId() { return actor; }
            public UUID sessionId() { return session; }
            public long securityVersion() { return 1; }
            public UUID requestId() { return trace; }
            public void requireCurrent(Object physical) { assertSame(resource(), physical); }
        }
        var caller = new Caller();
        var policy = new AtomicReference<>(java.util.Optional.of("isolated"));
        var disabled = new com.elogistic.backend.dispatch.api.PickupEligibility() {
            public Coverage currentCoverage(Object tx, View orders, Snapshot s) { return fail("unexpected coverage read"); }
        };
        var commands = new JdbcPickupStationCommands(source, "TEST", policy::get, PickupRequestLock.change(source),
                new JdbcPickupRequestReads(source, "TEST", policy::get),
                new JdbcCarrierNetworkReads(source, java.time.Clock.systemUTC()), disabled);
        for (boolean recovery : new boolean[]{false, true}) {
            assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                    () -> transaction.executeWithoutResult(status -> {
                        assertThrows(ScopeChanged.class, () -> {
                            if (recovery) commands.recoverAssignment(caller, site, selected, courier, key);
                            else commands.assign(caller, site, selected, courier, key);
                        });
                        assertTrue(status.isRollbackOnly());
                        assertTrue(available(request, false));
                        assertTrue(commandAvailable(actor, key));
                    }));
        }
        transaction.executeWithoutResult(status -> {
            // No genuine Station grants: never report an authoritative empty inbox.
            assertThrows(ScopeChanged.class, () -> commands.list(caller, null, 25));
            assertThrows(NotFound.class, () -> commands.detail(caller, assignment.id()));
            assertThrows(NotFound.class, () -> commands.lookup(caller, assignment.id(), key));
            assertThrows(NotFound.class, () -> commands.execute(caller, assignment, key, new Fail(Reason.INACCESSIBLE)));
            assertTrue(attemptAvailable(actor, key));
            assertTrue(available(request, false));
            policy.set(java.util.Optional.empty());
            assertThrows(ScopeChanged.class, () -> commands.detail(caller, assignment.id()));
            assertThrows(ScopeChanged.class, () -> commands.assign(caller, site, selected, courier, key));
            assertEquals(0L, sql.queryForObject("SELECT count(*) FROM dispatch.pickup_attempt", Long.class));
            assertEquals(0L, sql.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment", Long.class));
        });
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
        transaction.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () -> expired.get().read(admitted, input));
            assertFalse(status.isRollbackOnly());
        });
        var denied = new PickupAssignmentHistory.FreshBooking() {
            @Override public void requireCurrent(Object physical, Snapshot current) {
                admitted.requireCurrent(physical, current);
            }
            @Override public void requireNewBooking(Object physical, Snapshot current) {
                admitted.requireCurrent(physical, current);
                throw new SecurityException("DENIED");
            }
        };
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                () -> transaction.executeWithoutResult(status -> {
                    var lock = PickupRequestLock.acquire(source, resource(), request, CHANGE);
                    var fresh = lock.history(factory, locator);
                    assertThrows(SecurityException.class, () -> fresh.initializeFresh(denied, input));
                }));
        assertTrue(available(request, false));
        transaction.executeWithoutResult(status -> {
            assertThrows(IllegalStateException.class, () -> expired.get().initializeFresh(denied, input));
            assertFalse(status.isRollbackOnly(), "An escaped scope cannot roll back a different transaction");
        });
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

    /** Two independent runtime connections, no manufactured Booking, receipt or assignment. */
    public void assignmentCommandRequiresSourceAndRetainsActorKey() {
        var shipment = UUID.randomUUID();
        var station = new Ref(UUID.randomUUID(), 1);
        var slot = new Slot(new Ref(UUID.randomUUID(), 1), java.time.Instant.EPOCH,
                java.time.Instant.EPOCH.plusSeconds(60), java.time.ZoneOffset.UTC);
        var input = new Snapshot(new Ref(request, 1), new Booking(new Ref(UUID.randomUUID(), 1),
                UUID.randomUUID(), shipment), new Ref(UUID.randomUUID(), 1), station, slot,
                java.util.List.of(new Binding(UUID.randomUUID(), shipment)));
        var locator = new Current(input, input.booking(), input.parcels());
        var choice = new Choice(UUID.randomUUID(), station.id(), UUID.randomUUID(), input);
        var key = UUID.randomUUID();
        var wrong = new Choice(UUID.randomUUID(), station.id(), choice.courier(), input);
        var writer = new JdbcPickupAssignments(source, "TEST", () -> java.util.Optional.of("isolated"));
        var access = new JdbcPickupAssignments.Admission() {
            public void requireDispatcher(Object actual, String environment, Choice target) {
                assertSame(resource(), actual);
                assertEquals("TEST", environment);
                if (!choice.equals(target)) throw new IllegalStateException("DENIED");
            }
            public void requireCurrent(Object actual, Purpose purpose, Ref ref, UUID siteId) {
                assertSame(resource(), actual);
                assertEquals(Purpose.ASSIGNMENT, purpose);
                assertEquals(input.request(), ref);
                assertEquals(station.id(), siteId);
            }
            public boolean verifiedNonCodPickup(Object actual, Choice target) { return fail("no source"); }
            public Coverage currentCoverage(Object actual, Choice target) { return fail("no source"); }
            public Availability currentCourier(Object actual, Choice target) { return fail("no source"); }
            public SiteDetail currentStation(Object actual, Choice target) { return fail("no source"); }
        };
        transaction.executeWithoutResult(status -> {
            var exclusive = PickupRequestLock.acquire(source, resource(), request, CHANGE).exclusive();
            assertEquals("DENIED", assertThrows(IllegalStateException.class,
                    () -> writer.recover(locator, exclusive, access, key, wrong)).getMessage());
            assertTrue(commandAvailable(wrong.dispatcher(), key));
            assertEquals(Missing.UNAVAILABLE, writer.recover(locator, exclusive, access, key, choice));
            assertFalse(commandAvailable(choice.dispatcher(), key));
            assertTrue(commandAvailable(choice.dispatcher(), UUID.randomUUID()));
            assertTrue(commandAvailable(wrong.dispatcher(), key));
            assertEquals("PICKUP_ASSIGNMENT_UNAVAILABLE", assertThrows(IllegalStateException.class,
                    () -> writer.submit(null, locator, exclusive, access, key, choice)).getMessage());
            status.setRollbackOnly();
        });
        assertTrue(commandAvailable(choice.dispatcher(), key));
        // A denied submit must not allow the outer transaction to commit even when the caller catches it.
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                () -> transaction.executeWithoutResult(status -> {
                    var lock = PickupRequestLock.acquire(source, resource(), request, CHANGE);
                    assertEquals("DENIED", assertThrows(IllegalStateException.class,
                            () -> writer.submit(null, locator, lock.exclusive(), access, key, wrong)).getMessage());
                }));
        assertTrue(commandAvailable(wrong.dispatcher(), key));
        assertEquals(0, probe.queryForObject("SELECT count(*) FROM dispatch.pickup_assignment WHERE operation_key=?",
                Integer.class, key));
    }

    public void collectionCommandRequiresAssignmentAndRollsBackOnCaughtDenial() {
        var shipment = UUID.randomUUID();
        var station = new Ref(UUID.randomUUID(), 1);
        var slot = new Slot(new Ref(UUID.randomUUID(), 1), java.time.Instant.EPOCH,
                java.time.Instant.EPOCH.plusSeconds(60), java.time.ZoneOffset.UTC);
        var input = new Snapshot(new Ref(request, 1), new Booking(new Ref(UUID.randomUUID(), 1),
                UUID.randomUUID(), shipment), new Ref(UUID.randomUUID(), 1), station, slot,
                java.util.List.of(new Binding(UUID.randomUUID(), shipment)));
        var locator = new Current(input, input.booking(), input.parcels());
        var courier = UUID.randomUUID();
        var assignment = new Ref(UUID.randomUUID(), 1);
        var key = UUID.randomUUID();
        var identity = new AtomicReference<>(courier);
        var replaceWhileWaiting = new java.util.concurrent.atomic.AtomicBoolean();
        var writer = new JdbcPickupCollection(source, "TEST", () -> java.util.Optional.of("isolated"));
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        var access = new JdbcPickupCollection.Admission() {
            public UUID requireCommand(Object actual, String environment, Ref site, Ref ref, Ref selected) {
                assertSame(resource(), actual);
                assertEquals("TEST", environment);
                assertEquals(station, site);
                assertEquals(input.request(), ref);
                assertEquals(assignment, selected);
                if (revoked.get()) throw new SecurityException("DENIED");
                return replaceWhileWaiting.getAndSet(false) ? identity.getAndSet(UUID.randomUUID()) : identity.get();
            }
            public void requireCurrent(Object actual, Purpose purpose, Ref ref, UUID siteId) {
                fail("missing source");
            }
            public void requireOpen(Object actual, Target target, Snapshot assigned) {
                fail("missing source");
            }
        };
        transaction.executeWithoutResult(status -> {
            var lock = PickupRequestLock.acquire(source, resource(), request, CHANGE).exclusive();
            assertEquals(PickupCommandHistory.Status.UNAVAILABLE,
                    writer.recover(locator, locator, lock, access, key, assignment));
            assertFalse(attemptAvailable(courier, key));
            assertTrue(attemptAvailable(UUID.randomUUID(), key));
            assertTrue(attemptAvailable(courier, UUID.randomUUID()));
            assertTrue(commandAvailable(courier, key));
            assertThrows(IllegalStateException.class, () -> writer.submit(null, locator, locator, lock, access,
                    key, assignment, new Fail(Reason.INACCESSIBLE)));
            assertTrue(status.isRollbackOnly());
            status.setRollbackOnly();
        });
        assertTrue(attemptAvailable(courier, key));
        // An actor replacing the original after lock acquisition cannot reuse its authorization.
        replaceWhileWaiting.set(true);
        transaction.executeWithoutResult(status -> {
            var lock = PickupRequestLock.acquire(source, resource(), request, CHANGE).exclusive();
            assertThrows(IllegalStateException.class, () -> writer.recover(locator, locator, lock, access, key, assignment));
            assertNotEquals(courier, identity.get());
            assertFalse(attemptAvailable(courier, key));
            assertTrue(attemptAvailable(identity.get(), key));
        });
        assertTrue(attemptAvailable(courier, key));
        identity.set(courier);
        revoked.set(true);
        assertThrows(org.springframework.transaction.UnexpectedRollbackException.class,
                () -> transaction.executeWithoutResult(status -> {
                    var lock = PickupRequestLock.acquire(source, resource(), request, CHANGE).exclusive();
                    assertThrows(SecurityException.class, () -> writer.submit(null, locator, locator, lock, access,
                            key, assignment, new Fail(Reason.SENDER_ABSENT)));
                    assertTrue(attemptAvailable(courier, key));
                }));
        assertEquals(0, probe.queryForObject("SELECT count(*) FROM dispatch.pickup_attempt WHERE operation_key=?",
                Integer.class, key));
        assertEquals(0, probe.queryForObject("SELECT count(*) FROM dispatch.pilot_custody WHERE shipment_id=?",
                Integer.class, shipment));
    }

    private boolean attemptAvailable(UUID courier, UUID key) {
        return Boolean.TRUE.equals(probe.queryForObject(
                "SELECT pg_catalog.pg_try_advisory_xact_lock(pg_catalog.hashtextextended(?::text,0))",
                Boolean.class, "dispatch.pickup_attempt_command/v1:" + courier + ":" + key));
    }

    private boolean commandAvailable(UUID dispatcher, UUID key) {
        return Boolean.TRUE.equals(probe.queryForObject(
                "SELECT pg_catalog.pg_try_advisory_xact_lock(pg_catalog.hashtextextended(?::text,0))",
                Boolean.class, "dispatch.pickup_assignment_command/v1:" + dispatcher + ":" + key));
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
