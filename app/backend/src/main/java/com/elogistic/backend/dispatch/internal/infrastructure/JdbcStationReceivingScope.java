package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.RemittanceStations;
import com.elogistic.backend.dispatch.api.CashierShiftStations;
import java.util.function.Consumer;
import java.util.function.Function;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.LinehaulHandover;
import com.elogistic.backend.dispatch.api.LinehaulPlanning;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Change;
import com.elogistic.backend.dispatch.api.PickupDispatcher;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments.Grant;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Station;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.StationScan;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Joins an existing Identity transaction. V45 scope and closed L011 functions only.
 * No bean registration, direct custody DML or fallback to a different environment.
 */
public final class JdbcStationReceivingScope implements PickupReceivingRecovery, PickupReceivingInbox {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;
    private final BooleanSupplier collectionEnabled;

    public JdbcStationReceivingScope(DataSource source, String environment, BooleanSupplier enabled) {
        this(source, environment, enabled, () -> false);
    }

    public JdbcStationReceivingScope(DataSource source, String environment, BooleanSupplier enabled,
                                     BooleanSupplier collectionEnabled) {
        this.collectionEnabled = Objects.requireNonNull(collectionEnabled);
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(3);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
    }

    private enum View { LIST, DETAIL, RECEIPT }

    @Override public Page pendingPickups(LinehaulHandover.OpsAccess ops, UUID site, UUID after, int limit) {
        var input = PickupReceivingRows.window(after, limit);
        return operations(ops, site, Operation.PICKUP_READ, (resource, actor, scope) ->
                PickupReceivingRows.page(view(ops, actor, site, View.LIST, input), actor, site, after, limit));
    }

    @Override public Detail pickupDetail(LinehaulHandover.OpsAccess ops, UUID site, UUID proofId) {
        var input = PickupReceivingRows.locator(proofId);
        return operations(ops, site, Operation.PICKUP_READ, (resource, actor, scope) -> {
            var rows = PickupReceivingRows.detail(view(ops, actor, site, View.DETAIL, input), actor, site, proofId);
            return new Detail(rows.batch(), rows.parcels(), scope.canConfirmPickup());
        });
    }

    @Override public ReceiptSummary pickupReceipt(LinehaulHandover.OpsAccess ops, UUID site, UUID proofId) {
        var input = PickupReceivingRows.locator(proofId);
        return operations(ops, site, Operation.PICKUP_READ, (resource, actor, scope) ->
                PickupReceivingRows.receipt(view(ops, actor, site, View.RECEIPT, input), proofId));
    }

    // COMMAND deliberately stays on its separate confirmation-only path.
    private String view(LinehaulHandover.OpsAccess ops, UUID actor, UUID site, View mode, String input) {
        try {
            return jdbc.queryForObject("""
                    SELECT dispatch.pickup_receiving_read(?,?,?,?,?,?,?::jsonb)::text
                    """, String.class, actor, ops.sessionId(), ops.securityVersion(), environment, site, mode.name(), input);
        } catch (org.springframework.dao.DataAccessException unavailable) {
            throw PickupReceivingRows.unavailable();
        }
    }

    /** The target is the original Station scan context, independent of current admission. */
    public Result pickup(LinehaulHandover.OpsAccess ops, UUID site, PickupRequestReads orders,
                         PickupRequestReads.Access issued, PickupAssignmentReads.Source dispatch,
                         PickupAssignmentReads.Target target, List<StationScan> scans) {
        return operations(ops, site, Operation.PICKUP_CONFIRM, (resource, actor, scope) -> {
            if (target == null || target.station() == null) return Result.SOURCE_UNAVAILABLE;
            scope.require(Operation.PICKUP_CONFIRM, target.actorId(), target.station().id(), target.station().version());
            return PickupAssignmentReads.currentForReceiving(orders, issued, dispatch, resource, target, scans);
        });
    }

    public Scanned scanPickup(LinehaulHandover.OpsAccess ops, UUID site, PickupRequestReads orders,
                              PickupRequestReads.Access issued, Change change,
                              PickupReceivingCommands.Scan command) {
        return (Scanned) executePickup(ops, site, orders, issued, change, command, null);
    }

    public Confirmed confirmPickup(LinehaulHandover.OpsAccess ops, UUID site, PickupRequestReads orders,
                                   PilotHandling.PickupConfirmation issued, Change change,
                                   PickupReceivingCommands.Command command, PilotHandling handling) {
        if (ops == null || command == null) throw new ScopeChanged();
        var writer = handling == null ? null : PickupReceivingCommands.TrackingWriter.orders(
                handling, issued, ops.requestId(), command.target());
        return (Confirmed) executePickup(ops, site, orders, issued, change, command, writer);
    }

    private Recovered executePickup(LinehaulHandover.OpsAccess ops, UUID site, PickupRequestReads orders,
                                    PickupRequestReads.Access issued, Change change,
                                    PickupReceivingCommands.Input command,
                                    PickupReceivingCommands.TrackingWriter writer) {
        return operations(ops, site, Operation.PICKUP_CONFIRM, (resource, actor, scope) -> {
            if (command == null) throw new ScopeChanged();
            var target = command.target();
            scope.require(Operation.PICKUP_CONFIRM, target.actorId(), target.station().id(), target.station().version());
            var physical = physical(false);
            if (resource != physical.holder()) throw new ScopeChanged();
            if (change == null) throw new ScopeChanged();
            var admitted = AdmissionKey.current(ops);
            var dispatch = new JdbcPickupReceivingSource(jdbc, target, resource, change.acquire(resource, target.request().id()),
                    () -> {
                        same(physical);
                        admitted.requireSame(ops, resource);
                        scope.require(Operation.PICKUP_CONFIRM, actor, site, target.station().version());
                    }, () -> PickupReceivingRows.detail(view(ops, actor, site, View.DETAIL,
                            PickupReceivingRows.locator(target.proofId())), actor, site, target.proofId()));
            var key = command.key();
            dispatch.lockCommand(key);
            var session = ops.sessionId();
            long security = ops.securityVersion();
            var request = ops.requestId();
            var lookup = PickupReceivingHistory.lookup(key);
            var store = new PickupReceivingCommands.Store() {
                public PickupReceivingCommands.Lookup lookup() {
                    var raw = commandHistory(actor, session, security, site, lookup);
                    same(physical);
                    ops.requireCurrent(resource);
                    return PickupReceivingHistory.prior(raw, actor, site, command);
                }

                public List<StationScan> lockedScans() {
                    same(physical);
                    ops.requireCurrent(resource);
                    if (!(command instanceof PickupReceivingCommands.Command confirm)) throw new ScopeChanged();
                    return dispatch.lockScans(confirm.scanIds());
                }

                public PickupReceivingCommands.Submission submit() {
                    same(physical);
                    ops.requireCurrent(resource);
                    String raw;
                    try {
                        raw = jdbc.queryForObject("""
                                SELECT dispatch.pickup_receiving_command(?,?,?,?,?,?,?,?,?::jsonb)::text
                                """, String.class, actor, session, security, request, environment, site, key,
                                command instanceof PickupReceivingCommands.Scan
                                        ? "PICKUP_RECEIVING_SCAN" : "PICKUP_RECEIVING_CONFIRM",
                                PickupReceivingHistory.selection(command));
                    } catch (org.springframework.dao.DataAccessException unavailable) {
                        throw PickupReceivingHistory.unavailable();
                    }
                    same(physical);
                    ops.requireCurrent(resource);
                    return PickupReceivingHistory.submitted(raw, actor, site, command);
                }
            };
            Recovered result = switch (command) {
                case PickupReceivingCommands.Scan scan ->
                        PickupReceivingCommands.scan(scan, store, orders, issued, dispatch, resource);
                case PickupReceivingCommands.Command confirm ->
                        PickupReceivingCommands.confirm(confirm, store, writer == null ? null : (tx, event, parcels) -> {
                            same(physical);
                            ops.requireCurrent(resource);
                            if (tx != resource || !environment.equals(event.environment()))
                                throw PickupReceivingHistory.unavailable();
                            writer.append(tx, event, parcels);
                            same(physical);
                            ops.requireCurrent(resource);
                        }, orders, issued, dispatch, resource);
            };
            var recorded = verifiedHistory(ops, actor, site, key, target, physical, command);
            if (!result.equals(recorded)) throw PickupReceivingHistory.unavailable();
            return result;
        });
    }

    /**
     * Only the original clerk at this Site with current confirm rights can recover a lost response.
     * Recheck the immutable result at commit. Do not test for a current Courier holder on this path:
     * a genuine earlier confirmation may already have moved the parcels to another leg.
     */
    @Override public Recovered recoverPickup(LinehaulHandover.OpsAccess ops, UUID site, UUID key,
                                              PickupAssignmentReads.Target selected) {
        return operations(ops, site, Operation.PICKUP_CONFIRM, (resource, actor, scope) -> {
            if (selected == null || selected.station() == null || !actor.equals(selected.actorId())
                    || !site.equals(selected.station().id())) throw new ScopeChanged();
            var physical = physical(false);
            if (resource != physical.holder()) throw new ScopeChanged();
            return verifiedHistory(ops, actor, site, key, selected, physical, null);
        });
    }

    private Recovered verifiedHistory(LinehaulHandover.OpsAccess ops, UUID actor, UUID site, UUID key,
                                      PickupAssignmentReads.Target selected, Physical physical,
                                      PickupReceivingCommands.Input command) {
        same(physical);
        ops.requireCurrent(physical.holder());
        var lookup = PickupReceivingHistory.lookup(key);
        var session = ops.sessionId();
        long security = ops.securityVersion();
        var raw = commandHistory(actor, session, security, site, lookup);
        same(physical);
        ops.requireCurrent(physical.holder());
        var result = PickupReceivingHistory.decode(raw, actor, site, key, selected, command);
        if (result instanceof Confirmed confirmed && !environment.equals(confirmed.tracking().environment()))
            throw PickupReceivingHistory.unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                same(physical);
                if (readOnly || !raw.equals(commandHistory(actor, session, security, site, lookup)))
                    throw new ScopeChanged();
            }
        });
        return result;
    }

    private String commandHistory(UUID actor, UUID session, long security, UUID site, String lookup) {
        try {
            return jdbc.queryForObject("""
                    SELECT dispatch.pickup_receiving_read(?,?,?,?,?,'COMMAND',?::jsonb)::text
                    """, String.class, actor, session, security, environment, site, lookup);
        } catch (org.springframework.dao.DataAccessException unavailable) {
            throw PickupReceivingHistory.unavailable();
        }
    }

    /** Command recovery, including original-key replay, needs the original confirm permission. */
    public <T> T operations(LinehaulHandover.OpsAccess ops, UUID site, Operation operation, Work<T> work) {
        if (operation == null || operation.finiteStation() || operation.courierTask() || operation.courierHandback()) throw new ScopeChanged();
        return with(ops, site, operation, (resource, station) ->
                StationReceivingScope.ops(operation, environment, ops, resource, site, station), work);
    }

    /** After roster, slot and capacity checks. An ineligible target is not a failed operator admission. */
    java.util.Optional<String> pickupCandidate(Object resource, StationReceivingScope dispatcher, PickupDispatcher ops,
                                                UUID site, long siteVersion, UUID courier) {
        var original = physical(true);
        if (resource != original.holder() || courier == null) throw new ScopeChanged();
        var admitted = AdmissionKey.current(ops);
        admitted.requireSame(ops, resource);
        dispatcher.require(Operation.PICKUP_ASSIGNMENT_WRITE, admitted.actor(), site, siteVersion);
        dispatcher.requireUnchanged(read(admitted.actor(), site));
        java.util.function.Consumer<Station> target;
        try {
            target = dispatcher.pickupAssignee(courier, read(courier, site));
        } catch (ScopeChanged ineligible) {
            return java.util.Optional.empty();
        }
        var name = ops.pickupCourierDisplayName(resource, courier);
        same(original);
        admitted.requireSame(ops, resource);
        if (name == null) throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
        if (name.isPresent()) {
            target.accept(read(courier, site));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw new ScopeChanged();
                    same(original);
                    target.accept(read(courier, site));
                }
            });
        }
        return name;
    }

    /** Only for a new assignment. Never infer a schedule from these grants or re-authorize a historical receipt. */
    public void requirePickupCourier(Object resource, StationReceivingScope dispatcher, CourierSites.Access access,
                                     UUID site, long siteVersion, UUID courier) {
        var original = physical(true);
        try {
            if (resource != original.holder() || dispatcher == null || courier == null
                    || !(access instanceof PickupDispatcher ops))
                throw new ScopeChanged();
            var admitted = AdmissionKey.current(ops);
            admitted.requireSame(ops, resource);
            dispatcher.require(Operation.PICKUP_ASSIGNMENT_WRITE, admitted.actor(), site, siteVersion);
            dispatcher.requireUnchanged(read(admitted.actor(), site));
            var target = dispatcher.pickupAssignee(courier, read(courier, site));
            ops.requirePickupCourier(resource, courier);
            same(original);
            admitted.requireSame(ops, resource);
            target.accept(read(courier, site));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw new ScopeChanged();
                    same(original);
                    target.accept(read(courier, site));
                }
            });
        } catch (RuntimeException | Error failure) {
            original.holder().setRollbackOnly();
            throw failure;
        }
    }

    /** Explicit SOURCE/TEST composition only. No Spring registration or shared Pickup switch. */
    public static CourierSites.CodStations codStations(DataSource source, String environment, BooleanSupplier enabled) {
        var gate = new JdbcStationReceivingScope(source, environment, enabled);
        return new CourierSites.CodStations() {
            @Override public <T> T withStation(LinehaulPlanning.CourierAccess admission, UUID station,
                    CourierSites.CodOperation operation, java.util.function.Function<CourierSites.CodStation, T> work) {
                return gate.cod(admission, station, operation, work);
            }
        };
    }

    /** Explicit isolated TEST composition. The Cashier is a target, never a nested login. */
    public static CashierShiftStations cashierShiftStations(DataSource source, BooleanSupplier enabled) {
        var gate = new JdbcStationReceivingScope(source, "TEST", enabled);
        return new CashierShiftStations.Directory() {
            public <T> T withManager(LinehaulHandover.OpsAccess manager, UUID site,
                                     java.util.function.BiFunction<Object, Consumer<Object>, T> work) {
                return gate.shift(manager, site, Operation.SHIFT_ASSIGN, null,
                        guard -> work.apply(gate.physical(false).holder(), guard));
            }

            public <T> T candidates(LinehaulHandover.OpsAccess manager, UUID site,
                    java.util.function.BiFunction<Object, java.util.function.Predicate<UUID>, T> work) {
                return gate.with(manager, site, Operation.SHIFT_ASSIGN,
                        (tx, station) -> StationReceivingScope.shift(Operation.SHIFT_ASSIGN, "TEST", manager, tx, site, station),
                        (tx, actor, scope) -> {
                            var original = gate.physical(false);
                            var admitted = AdmissionKey.current(manager);
                            class Filter implements java.util.function.Predicate<UUID> {
                                boolean live = true;
                                public boolean test(UUID account) {
                                    if (!live || Thread.currentThread() != original.thread()) throw new ScopeChanged();
                                    gate.same(original);
                                    admitted.requireSame(manager, tx);
                                    if (account == null || actor.equals(account)) return false;
                                    Consumer<Station> check;
                                    try {
                                        check = scope.cashierTarget(account, gate.read(account, site, true));
                                    } catch (ScopeChanged ineligible) {
                                        return false;
                                    }
                                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                                        @Override public void beforeCommit(boolean readOnly) {
                                            gate.same(original);
                                            check.accept(gate.read(account, site, true));
                                        }
                                    });
                                    return true;
                                }
                            }
                            var filter = new Filter();
                            try { return work.apply(tx, filter); }
                            finally { filter.live = false; }
                        });
            }
            public <T> T assign(LinehaulHandover.OpsAccess manager, UUID station, UUID cashier,
                                Function<Consumer<Object>, T> work) {
                return gate.shift(manager, station, Operation.SHIFT_ASSIGN, Objects.requireNonNull(cashier), work);
            }
            public <T> T open(RemittanceStations.Actor cashier, UUID station, Function<Consumer<Object>, T> work) {
                return gate.shift(cashier, station, Operation.SHIFT_OPEN, null, work);
            }
        };
    }

    private <T> T shift(CourierSites.Access access, UUID site, Operation operation, UUID target,
                        Function<Consumer<Object>, T> work) {
        return with(access, site, operation, (resource, station) ->
                StationReceivingScope.shift(operation, environment, access, resource, site, station),
                (resource, actor, scope) -> {
                    var original = physical(false);
                    var admitted = AdmissionKey.current(access);
                    var check = target == null ? null : scope.cashierTarget(target, read(target, site, true));
                    if (check != null) {
                        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                            @Override public void beforeCommit(boolean readOnly) {
                                same(original);
                                check.accept(read(target, site, true));
                            }
                        });
                    }
                    class Bound implements Consumer<Object> {
                        boolean active = true;
                        public void accept(Object actual) {
                            if (!active || Thread.currentThread() != original.thread()) throw new ScopeChanged();
                            try {
                                if (actual != resource) throw new ScopeChanged();
                                same(original);
                                admitted.requireSame(access, resource);
                                scope.requireUnchanged(read(actor, site, true));
                                if (check != null) check.accept(read(target, site, true));
                            } catch (RuntimeException | Error failure) {
                                original.holder().setRollbackOnly();
                                throw failure;
                            }
                        }
                    }
                    var bound = new Bound();
                    try {
                        bound.accept(resource);
                        T result = work.apply(bound);
                        bound.accept(resource);
                        return result;
                    } finally { bound.active = false; }
                });
    }

    /** Explicit opt-in for FIN03-WORKFORCE-ISOLATED-1 only. No Spring registration. */
    public static RemittanceStations remittanceStations(DataSource source, BooleanSupplier enabled) {
        var gate = new JdbcStationReceivingScope(source, "TEST", enabled);
        return gate::remittance;
    }

    private <T> T remittance(RemittanceStations.Actor access, UUID site, RemittanceStations.Action requested,
                             java.util.function.Function<RemittanceStations.Proof, T> work) {
        if (requested == null || work == null) throw new ScopeChanged();
        var operation = Operation.valueOf(requested.name());
        return with(access, site, operation, (resource, station) ->
                StationReceivingScope.remittance(operation, environment, access, resource, site, station),
                (resource, actor, scope) -> {
                    var original = physical(false);
                    var key = AdmissionKey.current(access);
                    var cashier = access.cashier();
                    final class Bound implements RemittanceStations.Proof {
                        private boolean live = true;
                        public void requireCurrent(Object bound, RemittanceStations.Action action, UUID who,
                                                   UUID station, String permission) {
                            if (!live || Thread.currentThread() != original.thread()) throw new ScopeChanged();
                            try {
                                if (bound != resource || requested != action || !actor.equals(who)
                                        || !site.equals(station) || cashier != access.cashier()) throw new ScopeChanged();
                                same(original);
                                key.requireSame(access, resource);
                                scope.requireRemittancePermission(permission);
                                scope.requireUnchanged(read(actor, site, true));
                                same(original);
                                key.requireSame(access, resource);
                            } catch (RuntimeException | Error failure) {
                                original.holder().setRollbackOnly();
                                throw failure;
                            }
                        }
                    }
                    var proof = new Bound();
                    try { return work.apply(proof); }
                    finally { proof.live = false; }
                });
    }

    private <T> T cod(LinehaulPlanning.CourierAccess access, UUID site, CourierSites.CodOperation requested,
                      java.util.function.Function<CourierSites.CodStation, T> work) {
        if (requested == null || work == null || access instanceof LinehaulHandover.OpsAccess) throw new ScopeChanged();
        var operation = switch (requested) {
            case READ -> Operation.COD_READ;
            case CONFIRM -> Operation.COD_CONFIRM;
        };
        return with(access, site, operation, (resource, station) ->
                StationReceivingScope.cod(operation, environment, access, resource, site, station),
                (resource, actor, scope) -> {
                    var original = physical(false);
                    var key = AdmissionKey.current(access);
                    final class Proof implements CourierSites.CodStation {
                        private boolean active = true;
                        @Override public void requireCurrent(Object bound, String mode, UUID courier,
                                                             UUID station, CourierSites.CodOperation action) {
                            if (!active || original.thread() != Thread.currentThread() || bound != resource
                                    || !environment.equals(mode) || !actor.equals(courier)
                                    || !site.equals(station) || requested != action) throw new ScopeChanged();
                            same(original);
                            key.requireSame(access, resource);
                            scope.requireUnchanged(read(actor, site, true));
                            same(original);
                            key.requireSame(access, resource);
                        }
                    }
                    var proof = new Proof();
                    try {
                        return work.apply(proof);
                    } finally {
                        proof.active = false;
                    }
                });
    }


    public <T> T pickupTask(DeliveryAssignments.CourierAccess courier, UUID site, Operation operation, Work<T> work) {
        if (operation == null || !operation.courierTask()) throw new ScopeChanged();
        return with(courier, site, operation, (resource, station) ->
                StationReceivingScope.pickupTask(operation, environment, courier, resource, site, station), work);
    }

    /** Only inside the issuing Courier transaction. The immutable lookup still checks current Site grants. */
    public <T> T courierLookup(DeliveryAssignments.CourierAccess courier, UUID site, Work<T> work) {
        return with(courier, site, Operation.COURIER_HANDBACK_LOOKUP, (resource, station) ->
                StationReceivingScope.courierLookup(environment, courier, resource, site, station), work);
    }

    public <T> T courier(DeliveryAssignments.CourierAccess courier, ActiveAssignment assignment, Work<T> work) {
        if (assignment == null) throw new ScopeChanged();
        return with(courier, assignment.siteId(), Operation.COURIER_HANDBACK, (resource, station) ->
                StationReceivingScope.courier(environment, courier, resource, assignment, station), work);
    }

    @FunctionalInterface
    public interface Work<T> {
        T apply(Object resource, UUID actor, StationReceivingScope scope);
    }

    private interface Admission {
        StationReceivingScope check(Object resource, Station station);
    }

    private <T> T with(CourierSites.Access access, UUID site, Operation operation, Admission admission,
                       Work<T> work) {
        if (access == null || site == null || work == null) throw new ScopeChanged();
        var original = physical(operation.collection());
        access.requireCurrent(original.holder());
        var admitted = AdmissionKey.current(access);
        var actor = admitted.actor();
        if (actor == null) throw new ScopeChanged();
        try {
            // Match pickup_receiving_admit and the existing Identity → Network lock order.
            // A session may have changed while either transaction lock was waiting.
            if (operation.collection() || operation == Operation.PICKUP_READ || operation == Operation.PICKUP_CONFIRM)
                jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(5279420865908921433)", (row, index) -> 0);
            jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(730021,1)", (row, index) -> 0);
            same(original);
            admitted.requireSame(access, original.holder());
            var station = read(actor, site, operation.finiteStation());
            var scope = admission.check(original.holder(), station);
            scope.require(operation, actor, site, station.version());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    // Public Identity callbacks have expired. Re-read private Station facts on the same connection.
                    if (readOnly) throw new ScopeChanged();
                    same(original);
                    scope.requireUnchanged(read(actor, site, operation.finiteStation()));
                }
            });
            same(original);
            admitted.requireSame(access, original.holder());
            var result = work.apply(original.holder(), actor, scope);
            same(original);
            scope.requireUnchanged(read(actor, site, operation.finiteStation()));
            admitted.requireSame(access, original.holder());
            return result;
        } catch (RuntimeException | Error failure) {
            // A caller may handle a denied response inside the outer Identity transaction.
            // Never let that commit a Station write after admission or grant revalidation failed.
            original.holder().setRollbackOnly();
            throw failure;
        }
    }

    private record AdmissionKey(UUID actor, UUID session, long security, UUID request) {
        static AdmissionKey current(CourierSites.Access access) {
            return switch (access) {
                case LinehaulHandover.OpsAccess ops ->
                        new AdmissionKey(ops.accountId(), ops.sessionId(), ops.securityVersion(), ops.requestId());
                case LinehaulPlanning.CourierAccess courier ->
                        new AdmissionKey(courier.accountId(), courier.sessionId(), courier.securityVersion(), courier.requestId());
                case RemittanceStations.Actor staff ->
                        new AdmissionKey(staff.accountId(), staff.sessionId(), staff.securityVersion(), staff.requestId());
                default -> throw new ScopeChanged();
            };
        }

        void requireSame(CourierSites.Access access, Object resource) {
            access.requireCurrent(resource);
            if (!equals(current(access))) throw new ScopeChanged();
        }
    }

    private record Physical(ConnectionHolder holder, Connection connection, Thread thread, boolean collection) {}

    private Physical physical(boolean collection) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || !(collection ? collectionEnabled : enabled).getAsBoolean()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new ScopeChanged();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw new ScopeChanged();
            return new Physical(holder, connection, Thread.currentThread(), collection);
        } catch (SQLException error) {
            throw new ScopeChanged();
        }
    }

    private void same(Physical original) {
        var current = physical(original.collection());
        if (current.thread() != original.thread() || current.holder() != original.holder()
                || current.connection() != original.connection()) throw new ScopeChanged();
    }

    private Station read(UUID actor, UUID site) {
        return read(actor, site, false);
    }

    private Station read(UUID actor, UUID site, boolean cod) {
        // One database instant for the complete set, including an effective version change while waiting.
        return jdbc.query("""
            WITH t AS MATERIALIZED (SELECT clock_timestamp() AS observed)
            SELECT a.id,a.permission,a.effective_from,a.effective_to,a.version,v.version AS site_version,t.observed
            FROM t CROSS JOIN dispatch.carrier_site s
            JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            JOIN dispatch.operational_site_assignment a ON a.site_id=s.id
            WHERE s.id=? AND s.type='STATION' AND a.account_id=? AND a.state='ACTIVE'
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                             WHERE x.site_id=s.id AND x.effective_from<=t.observed)
              AND v.environment=? AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
              AND (v.effective_to IS NULL OR v.effective_to>t.observed)
              AND ((? AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
                    AND isfinite(a.effective_from) AND isfinite(a.effective_to)
                    AND a.permission IN ('SITE_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_CONFIRM',
                                         'COD_COLLECTION_READ','COD_COLLECTION_CONFIRM',
                                         'COD_REMITTANCE_READ','COD_REMITTANCE_SUBMIT','COD_CASHIER_READ',
                                         'COD_CASHIER_COUNT','COD_CASHIER_CLOSE','COD_CASHIER_ASSIGN'))
                   OR (NOT ? AND a.permission IN ('SITE_READ','PICKUP_RECEIVING_READ','PICKUP_RECEIVING_CONFIRM',
                                  'PICKUP_ASSIGNMENT_READ','PICKUP_ASSIGNMENT_WRITE','PICKUP_TASK_READ','PICKUP_CONFIRM',
                                    'STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM','DELIVERY_HANDBACK_CONFIRM')))
            """, rows -> {
                if (!rows.next()) throw new ScopeChanged();
                long version = rows.getLong("site_version");
                var observed = rows.getTimestamp("observed").toInstant();
                var grants = new java.util.ArrayList<Grant>();
                do {
                    grants.add(new Grant(rows.getObject("id", UUID.class), actor, site, rows.getString("permission"),
                            "ACTIVE", rows.getTimestamp("effective_from").toInstant(),
                            rows.getTimestamp("effective_to").toInstant(), rows.getLong("version")));
                } while (rows.next());
                return new Station(environment, site, version, observed, grants);
            }, site, actor, environment, cod, cod);
    }
}
