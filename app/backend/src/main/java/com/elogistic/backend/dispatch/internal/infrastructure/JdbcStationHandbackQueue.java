package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.api.StationHandbackInbox.*;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationHandbackScans;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationHandbackJournal.*;

/** Read-only BC-077 projection. No client-selected assignments or reusable custody proofs. */
public final class JdbcStationHandbackQueue {
    /** Bound by the shared Station issuer. Never accept a scope or a grant from the Web. */
    public interface Admission {
        <T> T receive(OpsAccess actor, UUID station, Work<T> work);
    }
    public interface Work<T> {
        T apply(Object tx, StationReceivingScope scope);
    }

    @FunctionalInterface
    public interface ScanWriter {
        UUID record(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station, ScanLookup input);
    }

    public StationHandbackInbox bind(Admission issuer) {
        return bind(issuer, (tx, actor, scope, station, input) -> { throw unavailable(); });
    }

    @FunctionalInterface
    public interface FinalOperation {
        StationReceipt apply(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station, ConfirmationLookup input);
    }

    public StationHandbackInbox bind(Admission issuer, ScanWriter writer) {
        FinalOperation disabled = (tx, actor, scope, station, input) -> { throw unavailable(); };
        return bind(issuer, writer, disabled, disabled);
    }

    public StationHandbackInbox bind(Admission issuer, ScanWriter writer,
                                     FinalOperation confirm, FinalOperation recovery) {
        Objects.requireNonNull(confirm);
        Objects.requireNonNull(recovery);
        Objects.requireNonNull(issuer);
        Objects.requireNonNull(writer);
        return new StationHandbackInbox() {
            public Page pending(OpsAccess actor, UUID station, Cursor cursor, int limit) {
                return issuer.receive(actor, station, (tx, scope) -> JdbcStationHandbackQueue.this
                        .pending(tx, actor, scope, station, cursor, limit));
            }
            public UUID scan(OpsAccess actor, UUID station, ScanLookup lookup) {
                return issuer.receive(actor, station, (tx, scope) -> writer.record(tx, actor, scope, station, lookup));
            }
            public UUID recoverScan(OpsAccess actor, UUID station, ScanLookup lookup) {
                return issuer.receive(actor, station, (tx, scope) -> recoverPendingScan(tx, actor, scope,
                        station, lookup.stationVersion(), lookup.confirmation(),
                        new Binding(lookup.parcel(), lookup.shipment()), lookup.key(), lookup.label()));
            }
            public StationReceipt confirm(OpsAccess actor, UUID station, ConfirmationLookup lookup) {
                return issuer.receive(actor, station, (tx, scope) -> confirm.apply(tx, actor, scope, station, lookup));
            }
            public StationReceipt recoverConfirmation(OpsAccess actor, UUID station, ConfirmationLookup lookup) {
                if (!lookup.confirmed()) throw unavailable();
                return issuer.receive(actor, station, (tx, scope) -> recovery.apply(tx, actor, scope, station, lookup));
            }
            public Detail detail(OpsAccess actor, UUID station, UUID confirmation) {
                return issuer.receive(actor, station, (tx, scope) -> JdbcStationHandbackQueue.this
                        .detail(tx, actor, scope, station, confirmation));
            }
        };
    }

    private final JdbcStationHandbackJournal journal;
    private final HandbackRequestReads orders;

    public JdbcStationHandbackQueue(DataSource source, BooleanSupplier enabled, HandbackRequestReads orders) {
        this.journal = new JdbcStationHandbackJournal(source, enabled);
        this.orders = Objects.requireNonNull(orders);
    }

    public Page pending(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station,
                        Cursor cursor, int limit) {
        if (limit < 1 || limit > 20) throw invalid();
        Map<String, Object> input = cursor == null ? Map.of("limit", limit)
                : Map.of("limit", limit, "after", cursor.after(), "stationVersion", cursor.stationVersion());
        return journal.queue(tx, actor, scope, station, QueueRead.PAGE, input, (root, current) -> {
            long revision = version(root.get("stationVersion"));
            var rows = root.get("items");
            if (!rows.isArray() || rows.size() > limit || cursor != null && cursor.stationVersion() != revision)
                throw unavailable();
            var summaries = new ArrayList<Summary>();
            UUID last = cursor == null ? null : cursor.after();
            for (var row : rows) {
                exact(row, "confirmation", "request", "requestVersion", "shipment", "count", "confirmedAt");
                var result = verified(tx, station, revision, row, current, false).detail();
                var id = result.summary().confirmation();
                if (last != null && last.toString().compareTo(id.toString()) >= 0) throw unavailable();
                last = id;
                summaries.add(result.summary());
            }
            Cursor next = null;
            if (!root.get("next").isNull()) {
                if (rows.size() != limit || !uuid(root, "next").equals(last)) throw unavailable();
                next = new Cursor(last, revision);
            }
            return new Page(revision, summaries, next);
        });
    }

    public Detail detail(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station, UUID confirmation) {
        return withDetail(tx, actor, scope, station, confirmation, Verified::detail);
    }

    /** Only while pending. No client-supplied Orders revision or Courier proof. */
    UUID recoverPendingScan(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station,
            long stationVersion, UUID confirmation, Binding parcel, UUID key, String label) {
        if (key == null || key.equals(new UUID(0, 0)) || stationVersion < 1 || parcel == null
                || label == null || label.isBlank()) throw invalid();
        journal.lockCommandKey(tx, actor, scope, station, stationVersion, key);
        return withDetail(tx, actor, scope, station, confirmation, verified -> {
            var view = verified.detail();
            if (view.stationVersion() != stationVersion || !view.summary().shipment().equals(parcel.shipmentId()))
                throw unavailable();
            var scanned = view.parcels().stream().filter(p -> p.parcel().equals(parcel.parcelId()) && p.scan() != null)
                    .findFirst().orElseThrow(JdbcStationHandbackQueue::unavailable);
            var target = new Target(station, stationVersion, actor.accountId(), verified.designation().request(), confirmation);
            var saved = journal.lookupScan(tx, actor, scope, target, key, parcel, StationHandbackScans.digest(label));
            if (!scanned.scan().equals(saved.id()) || !scanned.scannedAt().equals(saved.scannedAt()))
                throw unavailable();
            return saved.id();
        });
    }

    /** Internal projection of V95.10 plus the same current Orders designation. */
    record Verified(Detail detail, Designation designation, Map<Binding, HandbackRequestReads.Undelivered> retries) {
        Verified { retries = Map.copyOf(retries); }
        @Override public String toString() { return "VerifiedStationHandback[redacted]"; }
    }

    <T> T withDetail(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station,
            UUID confirmation, java.util.function.Function<Verified, T> work) {
        return withDetail(tx, actor, scope, station, confirmation, QueueRead.DETAIL, work);
    }

    <T> T withDetail(Object tx, OpsAccess actor, StationReceivingScope scope, UUID station,
            UUID confirmation, QueueRead mode, java.util.function.Function<Verified, T> work) {
        if (confirmation == null || confirmation.equals(new UUID(0, 0))
                || (mode != QueueRead.DETAIL && mode != QueueRead.FOR_CONFIRM)) throw invalid();
        return journal.queue(tx, actor, scope, station, mode, Map.of("confirmation", confirmation), (root, current) -> {
            var rows = root.get("items");
            if (!root.get("next").isNull() || !rows.isArray() || rows.size() != 1) throw unavailable();
            var row = rows.get(0);
            exact(row, "confirmation", "request", "requestVersion", "shipment", "count", "confirmedAt", "parcels");
            if (!confirmation.equals(uuid(row, "confirmation"))) throw unavailable();
            var result = verified(tx, station, version(root.get("stationVersion")), row, current, true);
            return work.apply(result);
        });
    }

    private static Revision requestOf(JsonNode row) {
        return new Revision(uuid(row, "request"), version(row.get("requestVersion")));
    }

    private Verified verified(Object tx, UUID station, long revision, JsonNode row, Runnable current, boolean detail) {
        var request = requestOf(row);
        var summary = new Summary(uuid(row, "confirmation"), uuid(row, "shipment"),
                Math.toIntExact(version(row.get("count"))), Instant.parse(row.get("confirmedAt").asString()));
        class Access implements HandbackRequestReads.Access {
            boolean active = true;
            public void requireCurrent(Object resource, Revision expected) {
                if (!active || tx != resource || !request.equals(expected)) throw unavailable();
                current.run();
            }
            public void requireDesignation(Object resource, Designation d) {
                requireCurrent(resource, d.request());
                if (!d.station().equals(new Revision(station, revision)) || !summary.shipment().equals(d.shipmentId())
                        || summary.count() != d.items().size()) throw unavailable();
            }
        }
        var access = new Access();
        try {
            return orders.read(access, request, view -> {
                view.requireCurrent(tx);
                if (!(view.result() instanceof HandbackRequestReads.Current live)) throw unavailable();
                var designation = live.designation();
                access.requireDesignation(tx, designation);
                var expected = new HashSet<UUID>();
                var retries = new HashMap<Binding, HandbackRequestReads.Undelivered>();
                for (var item : designation.items()) {
                    if (!expected.add(item.release().binding().parcelId())) throw unavailable();
                    if (live.expired().isPresent()) {
                        if (!live.expired().get().equals(view.requireExpiredSuccessor(tx, item))) throw unavailable();
                        continue;
                    }
                    var proof = view.requireUndelivered(tx, item);
                    if (detail && proof.approval().isPresent()) retries.put(item.release().binding(), proof);
                    if (!proof.current().equals(live.evidence().get(item.release().binding()))) throw unavailable();
                }
                view.requireCurrent(tx);
                access.requireCurrent(tx, request);
                var projection = new Detail(revision, summary, detail ? parcels(row.get("parcels"), expected) : List.of());
                return new Verified(projection, designation, retries);
            });
        } finally { access.active = false; }
    }

    private static List<Parcel> parcels(JsonNode items, Set<UUID> expected) {
        if (!items.isArray() || items.size() != expected.size()) throw unavailable();
        var scans = new HashSet<UUID>();
        var result = new ArrayList<Parcel>();
        for (var item : items) {
            exact(item, "parcel", "scan", "scannedAt");
            var id = uuid(item, "parcel");
            if (!expected.remove(id) || item.get("scan").isNull() != item.get("scannedAt").isNull()) throw unavailable();
            var scan = item.get("scan").isNull() ? null : uuid(item, "scan");
            if (scan != null && !scans.add(scan)) throw unavailable();
            result.add(new Parcel(id, scan, scan == null ? null : Instant.parse(item.get("scannedAt").asString())));
        }
        return List.copyOf(result);
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("VALIDATION_FAILED"); }
    private static IllegalStateException unavailable() { return new IllegalStateException("HANDBACK_QUEUE_UNAVAILABLE"); }
}
