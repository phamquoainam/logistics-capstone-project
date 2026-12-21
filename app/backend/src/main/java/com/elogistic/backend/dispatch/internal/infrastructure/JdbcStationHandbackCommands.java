package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Archived;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.KeyState;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Physical;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.PendingRetry;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.RetryEvidence;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationHandbackScans;
import com.elogistic.backend.dispatch.internal.application.StationHandbackScans.Recorded;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** BC-077, TEST only. Enter inside Identity and the designated Station confirmation scope.
 * The issuer supplies committed evidence, not input DTOs. No bean or route is registered. */
public final class JdbcStationHandbackCommands {
    private final JdbcStationHandbackJournal journal;
    private final JdbcStationHandbackQueue queue;
    private final JdbcTemplate jdbc;
    private final HandbackRequestReads requests;
    private final FailedDeliveryReads failures;

    public <T extends HandbackRequestReads & FailedDeliveryReads>
    JdbcStationHandbackCommands(DataSource data, BooleanSupplier enabled, T orders) {
        this(data, enabled, orders, orders);
    }

    public JdbcStationHandbackCommands(DataSource data, BooleanSupplier enabled,
            HandbackRequestReads orders, FailedDeliveryReads attempts) {
        journal = new JdbcStationHandbackJournal(data, enabled);
        queue = new JdbcStationHandbackQueue(data, enabled, orders);
        jdbc = new JdbcTemplate(data);
        jdbc.setQueryTimeout(5);
        requests = Objects.requireNonNull(orders);
        failures = Objects.requireNonNull(attempts);
    }

    /** Original release evidence is required for each second failure and only those failures. */
    public record Evidence(Designation designation, Committed courier, List<Scan> scans, Map<Binding,? extends RetryEvidence> retries) {
        public Evidence { scans = List.copyOf(scans); retries = Map.copyOf(retries); }
        JdbcStationHandbackJournal.Evidence history() {
            return new JdbcStationHandbackJournal.Evidence(designation, courier, scans);
        }
        @Override public String toString() { return "StationHandbackEvidence[redacted]"; }
    }

    /** The caller supplies the observed parcel and label. The pending queue supplies the
     * committed Courier confirmation and prior scans on this exact transaction. */
    public Scan scanPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID key,
            Binding parcel, String label, DeliveryAssignments assignments, StationDeliveryRelease releases) {
        Objects.requireNonNull(assignments);
        Objects.requireNonNull(releases);
        return scanPending(resource, actor, scope, station, stationVersion, confirmation, key, parcel, label,
                failure -> JdbcHandbackOriginalRelease.require(jdbc, resource, actor, station, failure, assignments, releases));
    }

    public Scan scanPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID key,
            Binding parcel, String label) {
        return scanPending(resource, actor, scope, station, stationVersion, confirmation, key, parcel, label, PendingRetry::new);
    }

    private Scan scanPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID key,
            Binding parcel, String label, Resolver resolver) {
        if (key == null || key.equals(new UUID(0, 0)) || parcel == null || label == null || label.isBlank()
                || stationVersion < 1) throw unavailable();
        journal.lockCommandKey(resource, actor, scope, station, stationVersion, key);
        return queue.withDetail(resource, actor, scope, station, confirmation, verified -> {
            var detail = verified.detail();
            var designation = verified.designation();
            if (detail.stationVersion() != stationVersion || !designation.shipmentId().equals(parcel.shipmentId())
                    || detail.parcels().stream().noneMatch(item -> item.parcel().equals(parcel.parcelId())))
                throw unavailable();
            var ready = prepare(resource, actor, station, verified, resolver);
            return scan(resource, actor, scope, ready.target(), key, ready.evidence(), parcel, label);
        });
    }

    /** Resolve the immutable inputs under the request lock. The client supplies no history or custody proofs. */
    public Receipt confirmPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID shipment, UUID key,
            List<UUID> scanIds, boolean confirmed, DeliveryAssignments assignments, StationDeliveryRelease releases) {
        Objects.requireNonNull(assignments);
        Objects.requireNonNull(releases);
        return confirmPending(resource, actor, scope, station, stationVersion, confirmation, shipment, key, scanIds, confirmed,
                failure -> JdbcHandbackOriginalRelease.require(jdbc, resource, actor, station, failure, assignments, releases));
    }

    public Receipt confirmPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID shipment, UUID key,
            List<UUID> scanIds, boolean confirmed) {
        return confirmPending(resource, actor, scope, station, stationVersion, confirmation, shipment, key, scanIds, confirmed,
                PendingRetry::new);
    }

    private Receipt confirmPending(Object resource, OpsAccess actor, StationReceivingScope scope,
            UUID station, long stationVersion, UUID confirmation, UUID shipment, UUID key,
            List<UUID> scanIds, boolean confirmed, Resolver resolver) {
        if (!confirmed || key == null || key.equals(new UUID(0, 0)) || stationVersion < 1 || shipment == null
                || scanIds == null || scanIds.isEmpty()) throw unavailable();
        var selected = List.copyOf(scanIds);
        journal.lockCommandKey(resource, actor, scope, station, stationVersion, key);
        return queue.withDetail(resource, actor, scope, station, confirmation,
                JdbcStationHandbackJournal.QueueRead.FOR_CONFIRM, verified -> {
            var detail = verified.detail();
            if (detail.stationVersion() != stationVersion || !shipment.equals(detail.summary().shipment())
                    || detail.parcels().size() != selected.size()
                    || !selected.stream().sorted().toList().equals(detail.parcels().stream()
                        .map(item -> item.scan()).filter(Objects::nonNull).sorted().toList())) throw unavailable();
            var ready = prepare(resource, actor, station, verified, resolver);
            return confirm(resource, actor, scope, ready.target(), key, ready.evidence(), selected, true);
        });
    }

    private record Prepared(Target target, Evidence evidence) {
        @Override public String toString() { return "PreparedHandback[redacted]"; }
    }

    @FunctionalInterface
    private interface Resolver {
        RetryEvidence read(HandbackRequestReads.Undelivered failure);
    }

    private Prepared prepare(Object resource, OpsAccess actor, UUID station, JdbcStationHandbackQueue.Verified verified,
                             Resolver resolver) {
        var detail = verified.detail();
        var designation = verified.designation();
        var confirmation = detail.summary().confirmation();
        var target = new Target(station, detail.stationVersion(), actor.accountId(), designation.request(), confirmation);
        // STATION_DETAIL verifies the non-COD quote and committed confirmation before projection.
        var courier = new Committed(designation, true, new StationHandback.Confirmation(confirmation,
                JdbcCourierHandbackEvidence.request(designation), designation.courierId(), detail.summary().confirmedAt()));
        var previous = new ArrayList<Scan>();
        for (var item : detail.parcels()) {
            if (item.scan() == null) continue;
            // V95.5 enforces this exact digest on insert. Orders independently checks every
            // recorded label before a new scan. Never generate the pending parcel's input.
            var digest = StationHandbackScans.digest("AP-P-" + item.parcel().toString().replace("-", ""));
            previous.add(new Scan(item.scan(), confirmation, station, target.clerk(),
                    new Binding(item.parcel(), designation.shipmentId()), item.scannedAt(), digest));
        }
        var retries = new java.util.HashMap<Binding, RetryEvidence>();
        for (var item : designation.items()) {
            var binding = item.release().binding();
            var failure = verified.retries().get(binding);
            if (failure == null) continue;
            retries.put(binding, resolver.read(failure));
        }
        actor.requireCurrent(resource);
        return new Prepared(target, new Evidence(designation, courier, previous, retries));
    }

    public Scan scan(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                     UUID key, Evidence facts, Binding expected, String label) {
        if (expected == null || label == null || label.isBlank()) throw unavailable();
        var digest = StationHandbackScans.digest(label);
        return journal.with(resource, actor, scope, target, key, facts.history(), null, expected, digest, locked -> {
            var store = new Store(resource, target, key, locked, facts, actor);
            var id = StationHandbackScans.register(scope, target, key, expected, label,
                    store, store, store, failures, store, resource);
            var scan = locked.scan(key);
            if (!id.equals(scan.id())) throw unavailable();
            return scan;
        });
    }

    public Receipt confirm(Object resource, OpsAccess actor, StationReceivingScope scope, Target target,
                           UUID key, Evidence facts, List<UUID> scanIds, boolean confirmed) {
        if (!confirmed) throw unavailable();
        var selected = List.copyOf(scanIds);
        return journal.with(resource, actor, scope, target, key, facts.history(), selected, null, null, locked -> {
            var store = new Store(resource, target, key, locked, facts, actor);
            return StationHandbackReview.confirm(scope, target, key, selected,
                    store, store, store, failures, store, resource);
        });
    }

    private final class Store implements StationHandbackReview.ConfirmationStore, StationHandbackScans.Store,
            HandbackRequestReads, HandbackRequestReads.Access, FailedDeliveryReads.Access {
        private final OpsAccess actor;
        private final Object resource;
        private final Target target;
        private final UUID key;
        private final JdbcStationHandbackJournal.Locked locked;
        private final Evidence facts;
        private HandbackRequestReads.View current;
        private Physical observed;

        Store(Object resource, Target target, UUID key, JdbcStationHandbackJournal.Locked locked, Evidence facts, OpsAccess actor) {
            this.actor = actor;
            this.resource = resource;
            this.target = target;
            this.key = key;
            this.locked = locked;
            this.facts = facts;
        }

        @Override public void requireCurrent(Object actual, Target expected, UUID operation) {
            locked.requireCurrent(actual, expected, operation);
        }
        @Override public void requireCurrent(Object actual, Target expected) {
            requireCurrent(actual, expected, key);
        }
        @Override public void requireCurrent(Object actual, Revision request) {
            requireCurrent(actual, target);
            if (!target.request().equals(request)) throw unavailable();
        }
        @Override public void requireCurrent(Object actual, Release release) {
            requireCurrent(actual, target);
            if (facts.designation().items().stream().anyMatch(i -> i.release().equals(release))) return;
            if (current == null || !(current.result() instanceof HandbackRequestReads.Current live)
                    || !facts.designation().equals(live.designation()) || live.expired().isEmpty()
                    || !live.expired().get().original().release().equals(release)) throw unavailable();
            current.requireCurrent(actual);
        }
        @Override public void requireDesignation(Object actual, Designation selected) {
            requireCurrent(actual, target);
            if (!facts.designation().equals(selected)) throw unavailable();
        }
        @Override public void requireStationScan(Object actual, Designation selected) {
            requireDesignation(actual, selected);
            if (locked.state() != KeyState.VERIFIED_UNUSED) throw unavailable();
        }

        @Override public <T> T read(HandbackRequestReads.Access access, Revision request,
                                     Function<HandbackRequestReads.View,T> work) {
            requireCurrent(resource, request);
            if (current != null || locked.state() != KeyState.VERIFIED_UNUSED) throw unavailable();
            return requests.read(access, request, view -> {
                requireCurrent(resource, request);
                view.requireCurrent(resource);
                current = view;
                try { return work.apply(view); }
                finally { current = null; }
            });
        }

        @Override public KeyState lockKey(Target expected, UUID operation) {
            requireCurrent(resource, expected, operation);
            return locked.state();
        }
        @Override public KeyState lockScanKey(Target expected, UUID operation) { return lockKey(expected, operation); }
        @Override public Archived original(UUID operation) { return locked.original(operation); }
        @Override public Recorded originalScan(UUID operation) {
            return new Recorded(target, operation, locked.scan(operation));
        }
        @Override public Committed lockCurrent(Revision request, UUID confirmationId) {
            requireCurrent(resource, request);
            if (current == null || !target.confirmationId().equals(confirmationId)) throw unavailable();
            current.requireCurrent(resource);
            return facts.courier();
        }
        @Override public Physical lockForScan(Target expected) { return observe(expected); }
        @Override public Physical lockPhysical(Target expected, List<UUID> scanIds) {
            if (!facts.scans().stream().map(Scan::id).sorted(Comparator.comparing(UUID::toString)).toList()
                    .equals(scanIds)) throw unavailable();
            return observe(expected);
        }
        private Physical observe(Target expected) {
            requireCurrent(resource, expected);
            if (current == null || observed != null) throw unavailable();
            var items = facts.designation().items().stream()
                    .sorted(Comparator.comparing(i -> i.release().binding().parcelId().toString())).toList();
            // Orders owns terminal absence and POD. Take every proof before any Dispatch lock.
            if (!(current.result() instanceof HandbackRequestReads.Current live)
                    || !facts.designation().equals(live.designation())) throw unavailable();
            if (live.expired().isPresent()) {
                var expired = current.requireExpiredSuccessor(resource, items.getFirst());
                if (!live.expired().get().equals(expired) || !facts.retries().isEmpty()) throw unavailable();
                JdbcHandbackOriginalRelease.verifyExpired(jdbc, resource, actor, target, expired);
            } else for (var item : items) {
                var proof = current.requireUndelivered(resource, item);
                var retry = facts.retries().get(item.release().binding());
                if (!item.release().equals(proof.current().failure().release())
                        || !item.attempt().equals(proof.current().failure().attempt())
                        || !item.history().equals(proof.current().failure().source().history())
                        || proof.approval().isPresent() != (retry != null)
                        || retry != null && !proof.approval().orElseThrow().equals(retry.approval()))
                    throw unavailable();
                if (retry instanceof PendingRetry pending && !proof.equals(pending.attempts()))
                    throw unavailable();
            }
            // The SQL proof re-enters STATION_DETAIL and can take Dispatch locks.
            // Resolve every Orders item first, even if the first parcel is a retry.
            for (var item : items) {
                if (facts.retries().get(item.release().binding()) instanceof PendingRetry pending) {
                    current.requireCurrent(resource);
                    JdbcHandbackOriginalRelease.verifyPending(jdbc, resource, actor, target, pending.attempts());
                }
            }
            var held = new ArrayList<StationHandback.Current>();
            for (var item : items) {
                current.requireCurrent(resource);
                held.add(holder(target, item.release()));
            }
            current.requireCurrent(resource);
            observed = new Physical(held, facts.scans(), facts.retries(), locked.observedAt());
            return observed;
        }
        @Override public void append(Recorded row) {
            requireCurrent(resource, row.target(), row.key());
            if (current != null || observed == null || !observed.observedAt().equals(row.scan().scannedAt()))
                throw unavailable();
            locked.record(row.scan().id());
        }
        @Override public void record(Target expected, UUID operation, Committed courier, Physical actual) {
            requireCurrent(resource, expected, operation);
            if (current != null || observed == null || actual != observed || !facts.courier().equals(courier))
                throw unavailable();
            locked.record(null);
        }
    }

    /** Only after Orders attests terminal NONE for this exact item. V95 repeats the locked checks on write. */
    private StationHandback.Current holder(Target target, Release release) {
        var binding = release.binding();
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(" +
                "'dispatch.delivery_assignment_revision/v1:' || ?::text,0))", (r,n) -> 0, binding.parcelId());
        return jdbc.queryForObject("""
                SELECT a.id, a.courier_id, a.site_id, a.version, p.current_movement_id, p.custody_version
                  FROM dispatch.delivery_assignment_revision r
                  JOIN dispatch.delivery_assignment a ON a.id=r.assignment_id AND a.version=r.assignment_version
                  JOIN dispatch.pilot_custody p ON p.parcel_id=r.parcel_id AND p.shipment_id=r.shipment_id
                 WHERE r.parcel_id=? AND r.shipment_id=? AND r.observation='ACTIVE'
                   AND r.revision=(SELECT max(x.revision) FROM dispatch.delivery_assignment_revision x
                                    WHERE x.parcel_id=r.parcel_id)
                   AND a.id=? AND a.version=? AND a.environment='TEST' AND a.state='ASSIGNED'
                   AND a.site_id=? AND a.courier_id=? AND p.current_courier_id=a.courier_id
                   AND p.current_holder_kind='COURIER' AND p.current_site_code IS NULL
                   AND p.current_movement_id=? AND p.custody_version=?
                """, (row, n) -> {
                    var assignment = new CurrentDeliveryFacts.ActiveAssignment(row.getObject(1, UUID.class),
                            row.getObject(2, UUID.class), row.getObject(3, UUID.class), row.getLong(4));
                    var fact = new CurrentDeliveryFacts.ParcelFact(binding, new CurrentDeliveryFacts.Present<>(assignment),
                            new CurrentDeliveryFacts.None<>());
                    return new StationHandback.Current(fact, assignment.courierId(), row.getObject(5, UUID.class),
                            new DeliveryAssignments.Item(binding, row.getLong(6)));
                }, binding.parcelId(), binding.shipmentId(), release.assignment().id(), release.assignment().version(),
                target.station(), release.courierId(), release.movementId(), release.custodyVersion());
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_STATION_UNAVAILABLE");
    }
}
