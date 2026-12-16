package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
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
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One bounded Orders window per transaction. All request locks precede Merchant slot checks. */
public final class JdbcPickupPool implements PickupPoolReads {
    private final JdbcStationReceivingScope stations;
    private final PickupRequestReads orders;
    private final PickupEligibility eligibility;
    private final CarrierNetworkReads network;
    private final JdbcTemplate jdbc;

    public JdbcPickupPool(DataSource source, String environment, BooleanSupplier enabled,
                          PickupRequestReads orders, PickupEligibility eligibility, CarrierNetworkReads network) {
        stations = new JdbcStationReceivingScope(source, environment, () -> false, enabled);
        this.orders = orders;
        this.eligibility = eligibility;
        this.network = network;
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Page list(PickupDispatcher dispatcher, Query query) {
        var station = query.station();
        var op = Operation.PICKUP_ASSIGNMENT_READ;
        return stations.operations(dispatcher, station.id(), op, (resource, actor, scope) -> {
            Runnable authorized = () -> {
                dispatcher.requireCurrent(resource);
                if (!actor.equals(dispatcher.accountId())) throw new CourierSites.ScopeChanged();
                scope.require(op, actor, station.id(), station.version());
            };
            authorized.run();
            var batch = orders.poolCandidates((physical, site) -> {
                if (physical != resource || !station.id().equals(site)) throw new CourierSites.ScopeChanged();
                authorized.run();
            }, station.id(), query.after(), 25);
            authorized.run();
            var page = window(query, batch, item -> inspect(item, resource, authorized));
            authorized.run();
            page.items().stream().map(row -> row.slot().end()).min(Instant::compareTo).ifPresent(end ->
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (!now().isBefore(end)) throw unavailable();
                    }
                }));
            return page;
        });
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
    }

    private Optional<Row> inspect(PoolCandidate item, Object resource, Runnable authorized) {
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
            var evidence = JdbcPickupAssignmentHistory.inspect(jdbc, load.first().snapshot());
            view.requireCurrent(resource);
            if (!open(evidence, load.first().snapshot()) || !now().isBefore(selected.slot().end()))
                return Optional.empty();
            var site = network.site(authorized::run, item.station().id());
            if (site == null) throw unavailable();
            if (!PickupAssignmentPolicy.coversSlot(selected, site)) return Optional.empty();
            var coverage = eligibility.currentCoverage(resource, view, selected);
            if (PickupAssignmentPolicy.coverage(selected, coverage) != PickupAssignmentPolicy.Result.ELIGIBLE)
                throw unavailable();
            view.requireCurrent(resource);
            var area = area(resource, authorized, load.first().snapshot(), selected);
            view.requireCurrent(resource);
            return Optional.of(new Row(selected.request(), selected.slot(), selected.parcels().size(), area));
        });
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
