package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.PickupDispatcher;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Station;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationReceivingScope;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierHandbackLookup;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads.CourierLookupAccess;
import com.elogistic.backend.orders.api.HandbackRequestReads.CourierRecovery;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.History;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationReceivingScopeTests {
    private final Instant start = Instant.parse("2026-12-16T00:00:00Z"), end = start.plusSeconds(90);
    private final UUID site = randomUUID(), clerk = randomUUID(), driver = randomUUID();
    private final Object resource = new Object();
    private boolean revoked;
    private class Session {
        private final UUID session = randomUUID(), request = randomUUID();
        public UUID sessionId() { return session; }
        public long securityVersion() { return 1; }
        public UUID requestId() { return request; }
        public void requireCurrent(Object actual) {
            if (actual != resource || revoked) throw new ScopeChanged();
        }
    }

    private class Clerk extends Session implements LinehaulHandover.OpsAccess {
        public UUID accountId() { return clerk; }
    }
    private class Driver extends Session implements DeliveryAssignments.CourierAccess {
        public UUID accountId() { return driver; }
    }
    private final Clerk ops = new Clerk();
    private final Driver courier = new Driver();
    private final ActiveAssignment assignment = new ActiveAssignment(randomUUID(), driver, site, 2);

    private Grant grant(UUID actor, String permission) {
        return new Grant(randomUUID(), actor, site, permission, "ACTIVE", start, end, 1);
    }
    private Station station(Grant... rows) { return new Station("TEST", site, 2, start, List.of(rows)); }
    private final Grant base = grant(clerk, "SITE_READ"), read = grant(clerk, "PICKUP_RECEIVING_READ"),
            write = grant(clerk, "PICKUP_RECEIVING_CONFIRM");
    private final Station original = station(base, read, write);

    private StationReceivingScope pickup(Station current) {
        return StationReceivingScope.ops(PICKUP_CONFIRM, "TEST", ops, resource, site, current);
    }

    @Test void pickupAssignmentAndCollectionGrantsCannotSubstituteForReceivingOrEachOther() {
        var dispatchRead = grant(clerk, "PICKUP_ASSIGNMENT_READ");
        var dispatchWrite = grant(clerk, "PICKUP_ASSIGNMENT_WRITE");
        var dispatch = station(base, dispatchRead, dispatchWrite);
        var taskBase = grant(driver, "SITE_READ");
        var taskRead = grant(driver, "PICKUP_TASK_READ");
        var taskWrite = grant(driver, "PICKUP_CONFIRM");
        var task = station(taskBase, taskRead, taskWrite);
        for (var operation : List.of(PICKUP_ASSIGNMENT_READ, PICKUP_ASSIGNMENT_WRITE)) {
            var scope = StationReceivingScope.ops(operation, "TEST", ops, resource, site, dispatch);
            scope.require(operation, clerk, site, 2);
            assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(operation, "TEST", ops, resource, site, original));
            assertThrows(ScopeChanged.class, () -> StationReceivingScope.pickupTask(operation, "TEST", courier, resource, site, task));
        }
        for (var operation : List.of(PICKUP_TASK_READ, PICKUP_TASK_CONFIRM)) {
            var scope = StationReceivingScope.pickupTask(operation, "TEST", courier, resource, site, task);
            scope.require(operation, driver, site, 2);
            assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(operation, "TEST", ops, resource, site, dispatch));
            assertThrows(ScopeChanged.class, () -> scope.requireUnchanged(new Station("TEST", site, 2, end, task.grants())));
            assertThrows(ScopeChanged.class, () -> scope.requireUnchanged(station(taskBase, grant(driver, taskRead.permission()), taskWrite)));
        }
        for (var partial : List.of(station(taskRead, taskWrite), station(taskBase, taskRead), station(taskBase, taskWrite),
                station(taskBase, taskRead, grant(driver, "DELIVERY_CONFIRM")), station(taskBase, taskRead, write))) {
            assertThrows(ScopeChanged.class, () ->
                    StationReceivingScope.pickupTask(PICKUP_TASK_CONFIRM, "TEST", courier, resource, site, partial));
        }
        for (var partial : List.of(station(dispatchRead, dispatchWrite), station(base, dispatchRead),
                station(base, dispatchWrite), station(base, dispatchRead, write))) {
            assertThrows(ScopeChanged.class, () ->
                    StationReceivingScope.ops(PICKUP_ASSIGNMENT_WRITE, "TEST", ops, resource, site, partial));
        }
        assertThrows(ScopeChanged.class, () -> pickup(dispatch));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.pickupTask(PICKUP_CONFIRM, "TEST", courier, resource, site, task));
    }

    @Test void pickupCollectionHasIndependentOptInAndRechecksItAtCommit() throws Exception {
        try (var b = new Boundary()) {
            b.readCode = "PICKUP_ASSIGNMENT_READ";
            b.writeCode = "PICKUP_ASSIGNMENT_WRITE";
            assertThrows(ScopeChanged.class, () -> b.adapter.operations(b.access, site, PICKUP_ASSIGNMENT_WRITE,
                    (tx, actor, scope) -> fail("receiving only")));
            verifyNoInteractions(b.lock);
            var enabled = new java.util.concurrent.atomic.AtomicBoolean(true);
            var adapter = new JdbcStationReceivingScope(b.source, "TEST", () -> false, enabled::get);
            assertThrows(ScopeChanged.class, () -> adapter.operations(b.access, site, PICKUP_READ,
                    (tx, actor, scope) -> fail("collection only")));
            adapter.operations(b.access, site, PICKUP_ASSIGNMENT_WRITE, (tx, actor, scope) -> {
                assertSame(b.holder, tx);
                scope.require(PICKUP_ASSIGNMENT_WRITE, clerk, site, 2);
                return null;
            });
            enabled.set(false);
            var check = TransactionSynchronizationManager.getSynchronizations().getFirst();
            assertThrows(ScopeChanged.class, () -> check.beforeCommit(false));
        }
    }

    @Test void courierCollectionRechecksTheTaskGrantAfterTheIdentityCallbackCloses() throws Exception {
        try (var b = new Boundary()) {
            b.readCode = "PICKUP_TASK_READ";
            b.writeCode = "PICKUP_CONFIRM";
            var adapter = new JdbcStationReceivingScope(b.source, "TEST", () -> false, () -> true);
            var nativeAccess = new Driver() {
                @Override public void requireCurrent(Object actual) {
                    assertSame(b.holder, actual);
                    assertFalse(b.denied, "Identity callback already closed");
                }
            };
            assertThrows(ScopeChanged.class, () -> adapter.pickupTask(nativeAccess, site, PICKUP_CONFIRM,
                    (tx, actor, scope) -> fail("not a Courier operation")));
            assertThrows(ScopeChanged.class, () -> adapter.operations(b.access, site, PICKUP_TASK_CONFIRM,
                    (tx, actor, scope) -> fail("not an Operations permission")));
            adapter.pickupTask(nativeAccess, site, PICKUP_TASK_CONFIRM, (tx, actor, scope) -> {
                assertSame(b.holder, tx);
                assertEquals(driver, actor);
                scope.require(PICKUP_TASK_CONFIRM, driver, site, 2);
                assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_TASK_CONFIRM, clerk, site, 2));
                return null;
            });
            b.denied = true;
            b.readOnlyGrants = true;
            var check = TransactionSynchronizationManager.getSynchronizations().getFirst();
            assertThrows(ScopeChanged.class, () -> check.beforeCommit(false));
        }
    }

    @Test void viewingPickupDoesNotAuthorizeScanConfirmationOrCommandRecovery() {
        var scope = StationReceivingScope.ops(PICKUP_READ, "TEST", ops, resource, site, station(base, read));
        scope.require(PICKUP_READ, clerk, site, 2);
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, site, 2));
        for (var incomplete : List.of(station(base, read), station(base, write), station(read, write),
                station(base, read, grant(clerk, "RECEIVING_CONFIRM")),
                station(base, read, grant(clerk, "STATION_HANDBACK_CONFIRM")))) {
            assertThrows(ScopeChanged.class, () -> pickup(incomplete));
        }
    }

    @Test void checksExactActorStationEnvironmentAndNativeTransaction() {
        var scope = pickup(original);
        scope.require(PICKUP_CONFIRM, clerk, site, 2);
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, driver, site, 2));
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, randomUUID(), 2));
        assertThrows(ScopeChanged.class, () -> scope.require(PICKUP_CONFIRM, clerk, site, 3));
        assertThrows(ScopeChanged.class, () -> pickup(station(base, read, grant(driver, write.permission()))));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(PICKUP_CONFIRM, "LOCAL", ops, resource, site, original));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(PICKUP_CONFIRM, "TEST", ops, new Object(), site, original));
        revoked = true;
        assertThrows(ScopeChanged.class, () -> pickup(original));
    }

    @Test void deniesExpiryReplacementRevocationAndChangedStationBeforeCommit() {
        var scope = pickup(original);
        scope.requireUnchanged(new Station("TEST", site, 2, end.minusNanos(1), List.of(write, base, read)));
        for (var changed : List.of(new Station("TEST", site, 2, end, original.grants()),
                new Station("TEST", site, 2, start.minusNanos(1), original.grants()),
                new Station("TEST", site, 3, start, original.grants()),
                new Station("LOCAL", site, 2, start, original.grants()),
                station(base, read, grant(clerk, write.permission())),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "REVOKED", start, end, 2)),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "ACTIVE", start, end, 2)))) {
            assertThrows(ScopeChanged.class, () -> scope.requireUnchanged(changed));
        }
    }

    @Test void ambiguousDuplicateOrUnboundedGrantsCannotProvideAuthority() {
        for (var invalid : List.of(station(base, read, write, grant(clerk, write.permission())),
                station(base, read, new Grant(read.id(), clerk, site, write.permission(), "ACTIVE", start, end, 1)),
                station(base, read, new Grant(write.id(), clerk, site, write.permission(), "ACTIVE", start, null, 1)),
                station(base, read, new Grant(write.id(), clerk, randomUUID(), write.permission(), "ACTIVE", start, end, 1)))) {
            assertThrows(ScopeChanged.class, () -> pickup(invalid));
        }
    }

    @Test void handbackNeedsItsOwnPermissionsOnBothSidesAndTheAssignedCourier() {
        var view = grant(clerk, "STATION_HANDBACK_READ");
        var receive = grant(clerk, "STATION_HANDBACK_CONFIRM");
        var driverSite = grant(driver, "SITE_READ");
        var returned = station(driverSite, grant(driver, "DELIVERY_HANDBACK_CONFIRM"));
        StationReceivingScope.ops(HANDBACK_READ, "TEST", ops, resource, site, station(base, view));
        StationReceivingScope.ops(HANDBACK_CONFIRM, "TEST", ops, resource, site, station(base, view, receive));
        StationReceivingScope.courier("TEST", courier, resource, assignment, returned)
                .require(COURIER_HANDBACK, driver, site, 2);
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(HANDBACK_CONFIRM,
                "TEST", ops, resource, site, station(base, view)));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.ops(COURIER_HANDBACK,
                "TEST", ops, resource, site, station(base, grant(clerk, "DELIVERY_HANDBACK_CONFIRM"))));
        assertThrows(ScopeChanged.class, () -> StationReceivingScope.courier("TEST", courier, resource, assignment,
                station(driverSite, grant(driver, "DELIVERY_FAILURE_CONFIRM"))));
        for (var other : List.of(new ActiveAssignment(assignment.id(), randomUUID(), site, 2),
                new ActiveAssignment(assignment.id(), driver, randomUUID(), 2))) {
            assertThrows(ScopeChanged.class, () -> StationReceivingScope.courier("TEST", courier, resource, other, returned));
        }
    }

    // Exercise the real adapter around a simulated V45 result. No database or authority is issued.
    @Test void pickupAssigneeNeedsDispatcherWriteAndAllTargetGrantsAtTheSameStationVersion() {
        var origin = station(base, grant(clerk, "PICKUP_ASSIGNMENT_READ"), grant(clerk, "PICKUP_ASSIGNMENT_WRITE"));
        var dispatcher = StationReceivingScope.ops(PICKUP_ASSIGNMENT_WRITE, "TEST", ops, resource, site, origin);
        var reader = StationReceivingScope.ops(PICKUP_ASSIGNMENT_READ, "TEST", ops, resource, site, origin);
        var a = grant(driver, "SITE_READ");
        var b = grant(driver, "PICKUP_TASK_READ");
        var c = grant(driver, "PICKUP_CONFIRM");
        var target = station(a, b, c);
        var recheck = dispatcher.pickupAssignee(driver, target);
        recheck.accept(target);
        assertThrows(ScopeChanged.class, () -> reader.pickupAssignee(driver, target));
        assertThrows(ScopeChanged.class, () -> dispatcher.pickupAssignee(clerk, origin));
        for (var bad : List.of(station(a, b), station(a, c), station(b, c), station(a, b, c, c),
                station(a, b, grant(clerk, "PICKUP_CONFIRM")), station(a, b, grant(driver, "PICKUP_RECEIVING_CONFIRM")),
                new Station("TEST", randomUUID(), 2, start, target.grants()),
                new Station("TEST", site, 3, start, target.grants()),
                new Station("LOCAL", site, 2, start, target.grants()),
                new Station("TEST", site, 2, end, target.grants()))) {
            assertThrows(ScopeChanged.class, () -> dispatcher.pickupAssignee(driver, bad));
            assertThrows(ScopeChanged.class, () -> recheck.accept(bad));
        }
        assertThrows(ScopeChanged.class, () -> recheck.accept(station(a, b, grant(driver, "PICKUP_CONFIRM"))));
    }

    @Test void pickupTargetRevocationIsRecheckedAfterDispatcherCallbackCloses() throws Exception {
        try (var tx = new Boundary()) {
            tx.assign();
            assertEquals(1, tx.verified);
            var checks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(2, checks.size());
            for (var sync : checks) sync.beforeCommit(false);
            tx.dropTargetGrant = true;
            checks.getFirst().beforeCommit(false);
            assertThrows(ScopeChanged.class, () -> checks.getLast().beforeCommit(false));
            assertEquals(1, tx.verified);
        }
    }

    @Test void pickupAssignmentFailsClosedWhenTargetIsMissingOrIdentityDenies() throws Exception {
        try (var tx = new Boundary()) {
            tx.dropTargetGrant = true;
            assertThrows(ScopeChanged.class, tx::assign);
            assertEquals(0, tx.verified);
            assertTrue(tx.holder.isRollbackOnly());
        }
        try (var tx = new Boundary()) {
            tx.denyTarget = true;
            assertThrows(ScopeChanged.class, tx::assign);
            assertEquals(1, tx.verified);
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    private final class Boundary implements AutoCloseable {
        private UUID selected;
        private boolean dropTargetGrant, denyTarget;
        private int verified;

        private final class Dispatcher extends Clerk implements PickupDispatcher {
            @Override public void requireCurrent(Object actual) { assertSame(holder, actual); }
            @Override public void requirePickupCourier(Object actual, UUID courierId) {
                assertSame(holder, actual);
                assertEquals(driver, courierId);
                verified++;
                if (denyTarget) throw new ScopeChanged();
            }
        }

        void assign() {
            readCode = "PICKUP_ASSIGNMENT_READ";
            writeCode = "PICKUP_ASSIGNMENT_WRITE";
            var dispatcher = new Dispatcher();
            var stations = new JdbcStationReceivingScope(source, "TEST", () -> false, () -> true);
            stations.operations(dispatcher, site, PICKUP_ASSIGNMENT_WRITE, (tx, actor, scope) -> {
                stations.requirePickupCourier(tx, scope, dispatcher, site, 2, driver);
                return null;
            });
        }

        private final javax.sql.DataSource source = mock(javax.sql.DataSource.class);
        private final java.sql.Connection connection = mock(java.sql.Connection.class);
        private final org.springframework.jdbc.datasource.ConnectionHolder holder =
                new org.springframework.jdbc.datasource.ConnectionHolder(connection);
        private final JdbcStationReceivingScope adapter = new JdbcStationReceivingScope(source, "TEST", () -> true);
        private final java.sql.Statement lock = mock(java.sql.Statement.class);
        private boolean denied;
        private boolean readOnlyGrants;
        private String readCode = read.permission(), writeCode = write.permission();
        private UUID session = randomUUID();
        private final LinehaulHandover.OpsAccess access = new Clerk() {
            @Override public UUID sessionId() { return session; }
            @Override public void requireCurrent(Object actual) {
                assertSame(holder, actual);
                if (denied) throw new ScopeChanged();
            }
        };

        private final Driver nativeActor = new Driver() {
            @Override public UUID sessionId() { return Boundary.this.session; }
            @Override public void requireCurrent(Object actual) { assertSame(holder, actual); }
        };

        void lookupDriver() {
            readCode = "DELIVERY_HANDBACK_CONFIRM";
            readOnlyGrants = true;
        }

        Boundary() throws java.sql.SQLException {
            when(connection.getTransactionIsolation()).thenReturn(java.sql.Connection.TRANSACTION_READ_COMMITTED);
            when(connection.createStatement()).thenReturn(lock);
            when(lock.executeQuery(contains("pg_advisory_xact_lock"))).thenAnswer(call -> mock(java.sql.ResultSet.class));
            var prepared = mock(java.sql.PreparedStatement.class);
            when(connection.prepareStatement(contains("dispatch.operational_site_assignment"))).thenReturn(prepared);
            doAnswer(call -> { selected = call.getArgument(1); return null; }).when(prepared).setObject(eq(2), any(UUID.class));
            when(prepared.executeQuery()).thenAnswer(call -> {
                boolean target = "PICKUP_ASSIGNMENT_WRITE".equals(writeCode) && driver.equals(selected);
                var rows = mock(java.sql.ResultSet.class);
                when(rows.next()).thenReturn(true, true, target ? !dropTargetGrant : !readOnlyGrants, false);
                when(rows.getLong("site_version")).thenReturn(2L);
                when(rows.getLong("version")).thenReturn(1L);
                when(rows.getTimestamp("observed")).thenReturn(java.sql.Timestamp.from(start));
                when(rows.getTimestamp("effective_from")).thenReturn(java.sql.Timestamp.from(start));
                when(rows.getTimestamp("effective_to")).thenReturn(java.sql.Timestamp.from(end));
                when(rows.getObject("id", UUID.class)).thenReturn(base.id(), read.id(), write.id());
                when(rows.getString("permission")).thenReturn(base.permission(),
                        target ? "PICKUP_TASK_READ" : readCode, target ? "PICKUP_CONFIRM" : writeCode);
                return rows;
            });
            TransactionSynchronizationManager.bindResource(source, holder);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.initSynchronization();
        }

        void attempt(Runnable work) {
            adapter.operations(access, site, PICKUP_CONFIRM, (tx, actor, scope) -> {
                assertSame(holder, tx);
                assertEquals(clerk, actor);
                work.run();
                return null;
            });
        }

        @Override public void close() {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.clear();
        }
    }

    @Test void readOnlyClerkUsesTheStationQueueWithoutReceivingCommandData() throws Exception {
        try (var tx = new Boundary()) {
            tx.readOnlyGrants = true;
            var read = mock(java.sql.PreparedStatement.class);
            when(tx.connection.prepareStatement(contains("dispatch.pickup_receiving_read"))).thenReturn(read);
            var result = mock(java.sql.ResultSet.class);
            when(read.executeQuery()).thenReturn(result);
            var metadata = mock(java.sql.ResultSetMetaData.class);
            when(metadata.getColumnCount()).thenReturn(1);
            when(result.getMetaData()).thenReturn(metadata);
            when(result.next()).thenReturn(true, false);
            when(result.getString(1)).thenReturn("{\"items\":[],\"nextAfter\":null}");
            var page = tx.adapter.pendingPickups(tx.access, site, null, 5);
            assertTrue(page.items().isEmpty());
            verify(read).setObject(1, clerk);
            verify(read).setObject(2, tx.session);
            verify(read).setString(4, "TEST");
            verify(read).setObject(5, site);
            verify(read).setString(6, "LIST");
            verify(read).setString(7, "{\"after\":null,\"limit\":5}");
            TransactionSynchronizationManager.getSynchronizations().getFirst().beforeCommit(false);
            assertFalse(tx.holder.isRollbackOnly());
            assertThrows(ScopeChanged.class, () -> tx.attempt(() -> fail("entered confirmation")));
            verify(read, times(1)).executeQuery();
        }
    }

    @Test void missingPickupSourceAbortsInsteadOfReturningAnEmptyPage() throws Exception {
        try (var tx = new Boundary()) {
            tx.readOnlyGrants = true;
            var read = mock(java.sql.PreparedStatement.class);
            when(tx.connection.prepareStatement(contains("dispatch.pickup_receiving_read"))).thenReturn(read);
            when(read.executeQuery()).thenThrow(new java.sql.SQLException("internal message", "42501"));
            var error = assertThrows(IllegalStateException.class,
                    () -> tx.adapter.pendingPickups(tx.access, site, null, 5));
            assertEquals("PICKUP_READ_UNAVAILABLE", error.getMessage());
            assertNull(error.getCause());
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void courierRestartRejectsMissingGrantEnvironmentOrKeyBeforeOrders() throws Exception {
        try (var tx = new Boundary()) {
            var orders = mock(CourierRecovery.class);
            var request = new Revision(randomUUID(), 1);
            assertThrows(ScopeChanged.class, () -> new JdbcCourierHandbackLookup(tx.source, "PRODUCTION", () -> true, orders));
            var lookup = new JdbcCourierHandbackLookup(tx.source, "TEST", () -> true, orders);
            assertThrows(ScopeChanged.class, () -> lookup.recover(tx.nativeActor, site, request, new UUID(0, 0)));
            assertThrows(ScopeChanged.class, () -> lookup.recover(tx.nativeActor, site, request, randomUUID()));
            verifyNoInteractions(orders);
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void courierRestartBindsResourceRequestStationActorAndKeyAndExpiresAfterCallback() throws Exception {
        try (var tx = new Boundary()) {
            tx.lookupDriver();
            var orders = mock(CourierRecovery.class);
            var request = new Revision(randomUUID(), 1);
            var key = randomUUID();
            var retained = new java.util.concurrent.atomic.AtomicReference<CourierLookupAccess>();
            doAnswer(call -> {
                CourierLookupAccess bound = call.getArgument(0);
                retained.set(bound);
                bound.requireLookup(tx.holder, request, site, driver, key);
                assertThrows(ScopeChanged.class, () -> bound.requireLookup(resource, request, site, driver, key));
                assertThrows(ScopeChanged.class, () -> bound.requireLookup(tx.holder,
                        new Revision(request.id(), 2), site, driver, key));
                assertThrows(ScopeChanged.class, () -> bound.requireLookup(tx.holder, request, randomUUID(), driver, key));
                assertThrows(ScopeChanged.class, () -> bound.requireLookup(tx.holder, request, site, clerk, key));
                assertThrows(ScopeChanged.class, () -> bound.requireLookup(tx.holder, request, site, driver, randomUUID()));
                return mock(Committed.class);
            }).when(orders).withOriginal(any(), eq(request), eq(site), eq(driver), eq(key), any());
            var lookup = new JdbcCourierHandbackLookup(tx.source, "TEST", () -> true, orders);
            assertThrows(ScopeChanged.class, () -> lookup.recover(tx.nativeActor, site, request, key));
            assertNotNull(retained.get());
            assertThrows(ScopeChanged.class, () -> retained.get().requireLookup(tx.holder, request, site, driver, key));
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void courierRestartCannotUseAnotherDesignationOrSkipInitialAdmission() throws Exception {
        for (boolean admit : new boolean[]{false, true}) {
            try (var tx = new Boundary()) {
                tx.lookupDriver();
                var orders = mock(CourierRecovery.class);
                var request = new Revision(randomUUID(), 1);
                var key = randomUUID();
                var original = mock(Designation.class);
                when(original.request()).thenReturn(new Revision(randomUUID(), 1));
                var history = mock(History.class);
                doAnswer(call -> {
                    CourierLookupAccess bound = call.getArgument(0);
                    if (admit) bound.requireLookup(tx.holder, request, site, driver, key);
                    java.util.function.BiFunction<Designation, History, Committed> callback = call.getArgument(5);
                    return callback.apply(original, history);
                }).when(orders).withOriginal(any(), eq(request), eq(site), eq(driver), eq(key), any());
                var lookup = new JdbcCourierHandbackLookup(tx.source, "TEST", () -> true, orders);
                assertThrows(ScopeChanged.class, () -> lookup.recover(tx.nativeActor, site, request, key));
                verify(original, times(admit ? 1 : 0)).request();
                verifyNoInteractions(history);
                assertTrue(tx.holder.isRollbackOnly());
            }
        }
    }

    @Test void courierLookupUsesIssuingTransactionAndCannotAuthorizeConfirmation() throws Exception {
        try (var tx = new Boundary()) {
            tx.lookupDriver();
            tx.adapter.courierLookup(tx.nativeActor, site, (actual, actor, scope) -> {
                assertSame(tx.holder, actual);
                assertEquals(driver, actor);
                scope.require(COURIER_HANDBACK_LOOKUP, actor, site, 2);
                assertThrows(ScopeChanged.class, () -> scope.require(COURIER_HANDBACK, actor, site, 2));
                assertThrows(ScopeChanged.class, () -> scope.require(COURIER_HANDBACK_LOOKUP, clerk, site, 2));
                return null;
            });
            var order = inOrder(tx.lock, tx.connection);
            verify(tx.lock, never()).executeQuery(contains("pg_advisory_xact_lock(5279420865908921433)"));
            order.verify(tx.lock).executeQuery(contains("pg_advisory_xact_lock_shared(730021,1)"));
            order.verify(tx.connection, calls(1)).prepareStatement(contains("dispatch.operational_site_assignment"));
            TransactionSynchronizationManager.getSynchronizations().getFirst().beforeCommit(false);
            assertFalse(tx.holder.isRollbackOnly());
            assertThrows(ScopeChanged.class, () -> tx.adapter.operations(tx.access, site, COURIER_HANDBACK_LOOKUP,
                    (actual, actor, scope) -> fail("clerk entered Courier lookup")));
        }
    }

    @Test void replacedCourierCannotReadDesignationAfterWaitingForNetwork() throws Exception {
        try (var tx = new Boundary()) {
            tx.lookupDriver();
            when(tx.lock.executeQuery(contains("pg_advisory_xact_lock_shared"))).thenAnswer(call -> {
                tx.session = randomUUID();
                return mock(java.sql.ResultSet.class);
            });
            assertThrows(ScopeChanged.class, () -> tx.adapter.courierLookup(tx.nativeActor, site,
                    (actual, actor, scope) -> fail("replaced session")));
            verify(tx.connection, never()).prepareStatement(contains("dispatch.operational_site_assignment"));
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void courierLookupRequiresCurrentGrantThroughCommit() throws Exception {
        try (var tx = new Boundary()) {
            tx.readOnlyGrants = true;
            assertThrows(ScopeChanged.class, () -> tx.adapter.courierLookup(tx.nativeActor, site,
                    (actual, actor, scope) -> fail("receiving grant used for handback")));
            assertTrue(tx.holder.isRollbackOnly());
        }
        try (var tx = new Boundary()) {
            tx.lookupDriver();
            tx.adapter.courierLookup(tx.nativeActor, site, (actual, actor, scope) -> null);
            tx.readCode = "SITE_READ";
            var check = TransactionSynchronizationManager.getSynchronizations().getFirst();
            assertThrows(ScopeChanged.class, () -> check.beforeCommit(false));
        }
    }

    @Test void pickupLocksIdentityBeforeNetworkAndRechecksSessionAfterWaiting() throws Exception {
        try (var tx = new Boundary()) {
            tx.attempt(() -> {});
            var order = inOrder(tx.lock, tx.connection);
            order.verify(tx.lock).executeQuery(contains("pg_advisory_xact_lock(5279420865908921433)"));
            order.verify(tx.lock).executeQuery(contains("pg_advisory_xact_lock_shared(730021,1)"));
            order.verify(tx.connection, calls(1)).prepareStatement(contains("dispatch.operational_site_assignment"));
        }
        try (var tx = new Boundary()) {
            when(tx.lock.executeQuery(contains("pg_advisory_xact_lock_shared"))).thenAnswer(call -> {
                tx.session = randomUUID();
                return mock(java.sql.ResultSet.class);
            });
            assertThrows(ScopeChanged.class, () -> tx.attempt(() -> fail("session replaced during lock wait")));
            verify(tx.connection, never()).prepareStatement(contains("dispatch.operational_site_assignment"));
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void caughtRevocationAfterStationWorkStillForcesRollback() throws Exception {
        try (var tx = new Boundary()) {
            assertThrows(ScopeChanged.class, () -> tx.attempt(() -> tx.denied = true));
            assertTrue(tx.denied);
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void alreadyAbortedTransactionCannotEnterStationWork() throws Exception {
        try (var tx = new Boundary()) {
            tx.holder.setRollbackOnly();
            assertThrows(ScopeChanged.class, () -> tx.attempt(() -> fail("entered aborted work")));
            verify(tx.connection, never()).createStatement();
        }
    }

    @Test void replacementSessionForSameClerkCannotFinishOriginalCommand() throws Exception {
        try (var tx = new Boundary()) {
            assertThrows(ScopeChanged.class, () -> tx.attempt(() -> tx.session = randomUUID()));
            assertTrue(tx.holder.isRollbackOnly());
        }
    }

    @Test void successfulStationWorkRetainsPrivateCommitCheckOnly() throws Exception {
        try (var tx = new Boundary()) {
            tx.attempt(() -> {});
            tx.denied = true; // Public callback ended, private grant recheck is still valid.
            var checks = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, checks.size());
            checks.getFirst().beforeCommit(false);
            assertFalse(tx.holder.isRollbackOnly());
        }
    }

    @Test void disabledProductionAndMissingPhysicalTransactionDenyBeforeAnyDatabaseOrWork() {
        for (var adapter : List.of(new JdbcStationReceivingScope(new DriverManagerDataSource(), "TEST", () -> false),
                new JdbcStationReceivingScope(new DriverManagerDataSource(), "PRODUCTION", () -> true),
                new JdbcStationReceivingScope(new DriverManagerDataSource(), "TEST", () -> true))) {
            assertThrows(ScopeChanged.class, () -> adapter.operations(ops, site, PICKUP_CONFIRM,
                    (tx, actor, version) -> fail("reached work")));
            assertThrows(ScopeChanged.class, () -> adapter.recoverPickup(ops, site, randomUUID(), null));
            assertThrows(ScopeChanged.class, () -> adapter.courierLookup(courier, site,
                    (tx, actor, version) -> fail("reached lookup")));
            assertThrows(ScopeChanged.class, () -> adapter.courier(courier, assignment,
                    (tx, actor, version) -> fail("reached work")));
        }
    }
}
