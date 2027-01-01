package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Roster;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** All request locks precede Merchant slot checks. */
public final class JdbcPickupPool implements PickupPoolReads {
    private final JdbcStationReceivingScope stations;
    private final PickupRequestReads orders;
    private final PickupEligibility eligibility;
    private final CarrierNetworkReads network;
    private final JdbcTemplate jdbc;
    private final JdbcPickupCourierSchedule schedule;
    private final String environment;
    private final BooleanSupplier replacements;
    private final boolean recoveryEnabled;

    public JdbcPickupPool(DataSource source, String environment, BooleanSupplier enabled,
                          PickupRequestReads orders, PickupEligibility eligibility, CarrierNetworkReads network) {
        this(source, environment, enabled, orders, eligibility, network, () -> false);
    }

    public JdbcPickupPool(DataSource source, String environment, BooleanSupplier enabled,
                          PickupRequestReads orders, PickupEligibility eligibility, CarrierNetworkReads network,
                          BooleanSupplier replacements) {
        this(source,environment,enabled,orders,eligibility,network,replacements,false);
    }

    public JdbcPickupPool(DataSource source, String environment, BooleanSupplier enabled,
                          PickupRequestReads orders, PickupEligibility eligibility, CarrierNetworkReads network,
                          BooleanSupplier replacements, boolean recoveryEnabled) {
        this.recoveryEnabled = recoveryEnabled && "TEST".equals(environment);
        this.replacements = Objects.requireNonNull(replacements);
        stations = new JdbcStationReceivingScope(source, environment, () -> false, enabled);
        this.environment = environment;
        schedule = new JdbcPickupCourierSchedule(source, environment, eligibility);
        this.orders = orders;
        this.eligibility = eligibility;
        this.network = network;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Page list(PickupDispatcher dispatcher, Query query) {
        var station = query.station();
        return read(dispatcher, station, (resource, authorized, access) -> {
            var batch = query.requestId() == null ? orders.poolCandidates(access, station.id(), query.after(), 25)
                    : orders.poolCandidates(access, station.id(), null, 1, query.requestId());
            authorized.run();
            var page = window(query, batch, item -> inspect(item, resource, authorized, load -> {
                var selected = load.selected().snapshot();
                if (!routeEligible(resource, authorized, load.orders(), selected)) return Optional.empty();
                var area = area(resource, authorized, load.first().snapshot(), selected);
                return Optional.of(new Row(selected.request(), selected.slot(), selected.parcels().size(), area));
            }));
            page.items().stream().map(row -> row.slot().end()).min(Instant::compareTo).ifPresent(this::retainDeadline);
            return page;
        });
    }

    private void retainDeadline(Instant end) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (!now().isBefore(end)) throw unavailable();
            }
        });
    }

    @Override public Summary summary(PickupDispatcher dispatcher, Ref station) {
        return read(dispatcher, station, (resource, authorized, access) -> {
            var observed = now();
            return summarize(station, observed, cursor -> orders.poolCandidates(access, station.id(), cursor, 25),
                    item -> inspect(item, resource, authorized, load -> {
                        var selected = load.selected().snapshot();
                        if (observed.isBefore(selected.slot().end())) {
                            var eligible = routeEligible(resource, authorized, load.orders(), selected);
                            if (!now().isBefore(selected.slot().end())) throw unavailable();
                            if (!eligible) return Optional.empty();
                            retainDeadline(selected.slot().end());
                        }
                        return Optional.of(selected.request());
                    }).isPresent());
        });
    }

    static Summary summarize(Ref station, Instant observed, Function<PoolCursor,PoolBatch> read,
                             Predicate<PoolCandidate> included) {
        // Lock each Orders window before taking any Merchant lock. No contact or area projection.
        var candidates = new ArrayList<PoolCandidate>();
        PoolCursor cursor = null;
        do {
            cursor = window(new Query(station, null, cursor, 25), read.apply(cursor), item -> {
                candidates.add(item);
                return Optional.empty();
            }).next();
        } while (cursor != null);
        long open = 0, due = 0, overdue = 0;
        for (var item : candidates) {
            if (!included.test(item)) continue;
            if (!observed.isBefore(item.slot().end())) overdue++;
            else {
                open++;
                if (!observed.isBefore(item.slot().start())) due++;
            }
        }
        return new Summary(open, due, overdue);
    }

    private interface PoolRead<T> {
        T apply(Object resource, Runnable authorized, PoolAccess access);
    }

    private <T> T read(PickupDispatcher dispatcher, Ref station, PoolRead<T> read) {
        var op = Operation.PICKUP_ASSIGNMENT_READ;
        return stations.operations(dispatcher, station.id(), op, (resource, actor, scope) -> {
            Runnable authorized = () -> {
                dispatcher.requireCurrent(resource);
                if (!actor.equals(dispatcher.accountId())) throw new CourierSites.ScopeChanged();
                scope.require(op, actor, station.id(), station.version());
            };
            authorized.run();
            PoolAccess access = (physical, site) -> {
                if (physical != resource || !station.id().equals(site)) throw new CourierSites.ScopeChanged();
                authorized.run();
            };
            var result = read.apply(resource, authorized, access);
            authorized.run();
            return result;
        });
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    @Override public List<Recovery> recoveries(PickupDispatcher dispatcher, Ref station) {
        if (!recoveryEnabled) throw new CourierSites.ScopeChanged();
        return stations.operations(dispatcher, station.id(), Operation.PICKUP_ASSIGNMENT_WRITE, (resource, actor, scope) -> {
            dispatcher.requireCurrent(resource);
            if (!actor.equals(dispatcher.accountId())) throw new CourierSites.ScopeChanged();
            scope.require(Operation.PICKUP_ASSIGNMENT_WRITE, actor, station.id(), station.version());
            return JdbcPickupRecovery.pending(jdbc,station,actor);
        });
    }

    @Override public Recovery confirm(PickupDispatcher dispatcher, Ref station, UUID consent, UUID key) {
        if (!recoveryEnabled) throw new CourierSites.ScopeChanged();
        return stations.operations(dispatcher, station.id(), Operation.PICKUP_ASSIGNMENT_WRITE, (resource, actor, scope) -> {
            Runnable check = () -> {
                dispatcher.requireCurrent(resource);
                if (!actor.equals(dispatcher.accountId())) throw new CourierSites.ScopeChanged();
                scope.require(Operation.PICKUP_ASSIGNMENT_WRITE, actor, station.id(), station.version());
            };
            check.run();
            var result = JdbcPickupRecovery.confirm(jdbc,station,actor,consent,key);
            check.run();
            // stations.operations revalidates private IAM and Station facts before commit.
            return result;
        });
    }

    @Override public Options candidates(PickupDispatcher dispatcher, Candidates query) {
        var station = query.station();
        var op = Operation.PICKUP_ASSIGNMENT_WRITE;
        return stations.operations(dispatcher, station.id(), op, (resource, actor, scope) -> {
            Runnable authorized = () -> {
                dispatcher.requireCurrent(resource);
                if (!actor.equals(dispatcher.accountId())) throw new CourierSites.ScopeChanged();
                scope.require(op, actor, station.id(), station.version());
            };
            authorized.run();
            return orders.currentForAssignment((physical, purpose, request, site) -> {
                if (physical != resource || purpose != Purpose.ASSIGNMENT || !query.request().equals(request)
                        || !station.id().equals(site)) throw new CourierSites.ScopeChanged();
                authorized.run();
            }, query.request(), view -> {
                view.requireCurrent(resource);
                if (view.result() == Unavailable.STALE || view.result() instanceof Cancelled) throw stale();
                if (!(view.result() instanceof Current)) throw unavailable();
                var load = JdbcPickupStationCommands.Load.resolve(view, resource, station, query.request());
                var original = load.first().snapshot();
                var selected = load.selected().snapshot();
                var previous = previousCourier(query, original, selected);
                if (!routeEligible(resource, authorized, view, selected)) throw stale();
                var roster = eligibility.currentRoster().orElseThrow(JdbcPickupPool::unavailable);
                if (!environment.equals(roster.environment())) throw unavailable();
                var result = options(query, selected.slot(), roster, actor, courier -> {
                    if (courier.equals(previous)) return Optional.empty();
                    var choice = new Choice(actor, station.id(), courier, selected);
                    int remaining = schedule.remaining(resource, choice, orders, authorized, roster);
                    if (remaining == 0) return Optional.empty();
                    return stations.pickupCandidate(resource, scope, dispatcher, station.id(), station.version(), courier)
                            .map(name -> new Candidate(name, remaining));
                });
                view.requireCurrent(resource);
                authorized.run();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (readOnly || eligibility.currentRoster().filter(roster::equals).isEmpty()
                                || !Objects.equals(previous, previousCourier(query, original, selected))
                                || !now().isBefore(selected.slot().end())) throw unavailable();
                    }
                });
                return result;
            });
        });
    }

    private static PickupAssignmentCommands.Rejected stale() {
        return new PickupAssignmentCommands.Rejected(PickupAssignmentCommands.Code.PRECONDITION_STALE);
    }

    private UUID previousCourier(Candidates query, Snapshot original, Snapshot selected) {
        var evidence = JdbcPickupAssignmentHistory.inspect(jdbc, original);
        boolean unassigned = open(evidence, original);
        if (query.previous() == null) {
            if (!unassigned) throw stale();
            return null;
        }
        if (!replacements.getAsBoolean()) throw unavailable();
        if (unassigned || evidence.assignments() != query.previous().version()) throw stale();
        return JdbcPickupAssignments.predecessor(jdbc, environment, selected, query.previous());
    }

    record Candidate(String name, int remaining) {}

    static Options options(Candidates query, Slot slot, Roster roster, UUID actor,
                           Function<UUID,Optional<Candidate>> resolve) {
        // Every reader locks Couriers in the same order. Never expose an ineligible ID as the cursor.
        var ids = roster.shifts().stream()
                .filter(shift -> shift.covers(query.station(), slot))
                .map(PickupCourierSchedule.Shift::courier)
                .filter(id -> !actor.equals(id) && (query.after() == null || id.toString().compareTo(query.after().toString()) > 0))
                .sorted(Comparator.comparing(UUID::toString)).toList();
        var items = new ArrayList<Courier>();
        UUID recommended = null;
        int mostRemaining = 0;
        for (var id : ids) {
            var candidate = resolve.apply(id);
            if (candidate == null) throw unavailable();
            if (candidate.isEmpty()) continue;
            if (items.size() == query.limit())
                return new Options(query.station(), query.request(), items, items.getLast().id());
            var eligible = candidate.get();
            items.add(new Courier(id, eligible.name()));
            if (eligible.remaining() > mostRemaining) {
                mostRemaining = eligible.remaining();
                recommended = id;
            }
        }
        return new Options(query.station(), query.request(), items, null, query.after() == null ? recommended : null);
    }

    private <T> Optional<T> inspect(PoolCandidate item, Object resource, Runnable authorized,
                                    Function<JdbcPickupStationCommands.Load, Optional<T>> project) {
        return orders.currentForAssignment((physical, purpose, request, site) -> {
            if (physical != resource || purpose != Purpose.ASSIGNMENT || !item.request().equals(request)
                    || !item.station().id().equals(site)) throw new CourierSites.ScopeChanged();
            authorized.run();
        }, item.request(), view -> {
            view.requireCurrent(resource);
            if (!(view.result() instanceof Current)) throw unavailable();
            var load = JdbcPickupStationCommands.Load.resolve(view, resource, item.station(), item.request());
            var selected = load.selected().snapshot();
            var route = view.bookedRoute(resource);
            if (!selected.slot().equals(item.slot()) || selected.parcels().size() != item.parcelCount()
                    || route == null || !route.booking().equals(selected.booking())
                    || !route.originAreaCode().equals(item.originAreaCode())) throw unavailable();
            if (!open(JdbcPickupAssignmentHistory.inspect(jdbc, load.first().snapshot()), load.first().snapshot()))
                return Optional.empty();
            var result = project.apply(load);
            view.requireCurrent(resource);
            return result;
        });
    }

    private boolean routeEligible(Object resource, Runnable authorized, View view, Snapshot selected) {
        view.requireCurrent(resource);
        if (!now().isBefore(selected.slot().end())) return false;
        var site = network.site(authorized::run, selected.station().id());
        if (site == null) throw unavailable();
        if (!PickupAssignmentPolicy.coversSlot(selected, site, "TEST".equals(environment)
                && eligibility.continuousPickup())) return false;
        var coverage = eligibility.currentCoverage(resource, view, selected);
        if (PickupAssignmentPolicy.coverage(selected, coverage) != PickupAssignmentPolicy.Result.ELIGIBLE)
            throw unavailable();
        view.requireCurrent(resource);
        return true;
    }

    /** Keep the Orders capability inside the verified open request view. Only private checks survive it. */
    private PoolArea area(Object resource, Runnable authorized, Snapshot original, Snapshot selected) {
        Runnable history = () -> {
            if (!open(JdbcPickupAssignmentHistory.inspect(jdbc, original), original)
                    || !now().isBefore(selected.slot().end())) throw unavailable();
        };
        var access = new AreaAccess(resource, selected, authorized, history);
        PoolArea result;
        try {
            result = orders.currentPoolArea(access, selected.request());
            if (result == null || access.checks < 2) throw unavailable();
        } finally {
            access.active = false;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { history.run(); }
        });
        return result;
    }

    static final class AreaAccess implements PoolAreaAccess {
        private final Object resource;
        private final Snapshot selected;
        private final Runnable authorized, history;
        private final Thread owner = Thread.currentThread();
        boolean active = true;
        private int checks;

        AreaAccess(Object resource, Snapshot selected, Runnable authorized, Runnable history) {
            this.resource = resource;
            this.selected = selected;
            this.authorized = authorized;
            this.history = history;
        }

        @Override public void requireCurrent(Object physical, Purpose purpose, Ref request, UUID site) {
            if (!active || owner != Thread.currentThread() || physical != resource || purpose != Purpose.ASSIGNMENT
                    || !selected.request().equals(request) || !selected.station().id().equals(site))
                throw new CourierSites.ScopeChanged();
            authorized.run();
        }

        @Override public void requireOpenUnassigned(Object physical, Snapshot locked) {
            if (!selected.equals(locked)) throw new CourierSites.ScopeChanged();
            requireCurrent(physical, Purpose.ASSIGNMENT, locked.request(), locked.station().id());
            history.run();
            authorized.run();
            checks++;
        }
    }

    static boolean open(Evidence evidence, Snapshot original) {
        if (original == null || original.request().version() != 1 || evidence == null
                || !original.equals(evidence.initial()) || evidence.assignments() < 0) throw unavailable();
        return evidence.assignments() == 0;
    }

    static Page window(Query query, PoolBatch batch, Function<PoolCandidate,Optional<Row>> projection) {
        if (batch == null || batch.items().size() > 25 || batch.hasMore() && batch.items().isEmpty())
            throw unavailable();
        if (query.requestId() != null && (batch.hasMore() || batch.items().size() > 1
                || batch.items().stream().anyMatch(item -> !query.requestId().equals(item.request().id()))))
            throw unavailable();
        var cursor = query.after();
        var items = new ArrayList<Row>();
        var ids = new HashSet<UUID>();
        int examined = 0;
        for (var item : batch.items()) {
            var position = item.cursor();
            if (!ids.add(item.request().id()) || !item.station().id().equals(query.station().id())
                    || cursor != null && !later(position, cursor)) throw unavailable();
            cursor = position;
            examined++;
            if (!item.station().equals(query.station()) || query.date() != null
                    && !query.date().equals(item.slot().start().atZone(item.slot().zone()).toLocalDate())) continue;
            projection.apply(item).ifPresent(row -> {
                if (!row.request().equals(item.request()) || !row.slot().equals(item.slot())
                        || row.parcelCount() != item.parcelCount()) throw unavailable();
                items.add(row);
            });
            if (items.size() == query.limit()) break;
        }
        return new Page(query.station(), items, batch.hasMore() || examined < batch.items().size() ? cursor : null);
    }

    private static boolean later(PoolCursor next, PoolCursor prior) {
        // PostgreSQL uuid ordering compares unsigned bytes. UUID.compareTo uses signed longs.
        int time = next.recordedAt().compareTo(prior.recordedAt());
        return time > 0 || time == 0 && next.requestId().toString().compareTo(prior.requestId().toString()) > 0;
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_POOL_UNAVAILABLE"); }
}
