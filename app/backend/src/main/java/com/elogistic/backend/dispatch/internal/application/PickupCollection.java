package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.elogistic.backend.orders.api.PickupRequestReads.Purpose.COLLECTION;

/** CUR-05. Review one new command after original-key recovery. No result is a receipt. */
public final class PickupCollection {
    private PickupCollection() {}

    public enum Reason { SENDER_ABSENT, GOODS_NOT_READY, HANDOVER_REFUSED, INACCESSIBLE }
    public sealed interface Command permits Scan, Confirm, Fail {}
    /** Expected binding is selected from the assigned load. Never look up an arbitrary label. */
    public record Scan(Binding expected, String barcode) implements Command {
        @Override public String toString() { return "Scan[redacted]"; }
    }
    public record Confirm(boolean received, List<UUID> scanIds) implements Command {
        public Confirm { scanIds = List.copyOf(scanIds); }
    }
    public record Fail(Reason reason) implements Command {}

    /** Courier and Station are derived from current admission. */
    public record Target(UUID courier, Ref station, Ref request, Ref assignment, Ref attempt) {
        public Target {
            if (missing(courier)) throw new IllegalArgumentException("PICKUP_COURIER_REQUIRED");
            Objects.requireNonNull(station);
            Objects.requireNonNull(request);
            Objects.requireNonNull(assignment);
            Objects.requireNonNull(attempt);
        }
    }
    /** A committed successful scan from Dispatch, never a client assertion. */
    public record Recorded(UUID id, Target target, Binding parcel, Instant observedAt, String labelSha256) {
        @Override public String toString() { return "Recorded[redacted]"; }
        boolean matches(Target selected, Instant startedAt, Instant asOf) {
            return labelSha256 != null && labelSha256.matches("[0-9a-f]{64}")
                    && !missing(id) && selected.equals(target) && observedAt != null
                    && !observedAt.isBefore(startedAt) && !observedAt.isAfter(asOf);
        }
    }
    public enum Possession { VERIFIED_UNHELD, HELD, UNAVAILABLE }
    public record Open(Target active, Snapshot assigned, Instant startedAt, Instant serverTime,
                       Possession possession, List<Recorded> scans) {
        public Open { if (scans != null) scans = List.copyOf(scans); }
    }
    public interface Source extends PickupRequestReads.Access {
        /** Enforce local/test policy, Site, task and confirmation authority on this transaction. */
        void requireCourier(Object resource, Target target);
        /** Under the request lock, lock the active assignment, attempt and exact sorted load.
         * Verify current Coverage, Site, slot and the complete non-COD load before issuing Open.
         * Retain private checks including server time through commit. */
        Open lockOpen(Object resource, Target target);

        /** Delegate to Orders inside this exact COLLECTION callback. Never retain the view,
         * synthesize a barcode or accept a hash based on format alone. */
        void requireRecordedCollectionScan(PickupRequestReads.View view, Object resource, Recorded scan);
    }

    public enum Decision {
        UNAVAILABLE, STALE, OUTSIDE_WINDOW, CUSTODY_CONFLICT, UNKNOWN_LABEL, DUPLICATE,
        INCOMPLETE, RECORD_SCAN, RECORD_FAILURE, RECORD_COLLECTION
    }

    /** A single issued scope with both the command-key lock and physical transaction checks. */
    public interface Store extends Source, PickupCommandHistory.Source {
        /** Append the reviewed effect and audit. Only a complete collection creates a proof and
         * initial Courier custody. Never store a raw barcode. Failure must abort the transaction. */
        void append(Object resource, UUID key, Target target, Command command);
    }

    /** Caller must roll back on any exception and expose the result only after commit. */
    public static PickupCommandHistory.Receipt submit(PickupRequestReads orders, Store store, Object resource,
                                                      UUID key, Target target, Command command) {
        var prior = PickupCommandHistory.retry(store, resource, key, target, command);
        if (prior instanceof PickupCommandHistory.Original original) return original.receipt();
        if (prior == PickupCommandHistory.Status.CONFLICT)
            throw new IllegalStateException("PICKUP_IDEMPOTENCY_CONFLICT");
        if (prior != PickupCommandHistory.Status.UNUSED) throw unavailable();

        var decision = review(orders, store, resource, target, command);
        switch (decision) {
            case RECORD_COLLECTION, RECORD_FAILURE, RECORD_SCAN -> {
                requireAccess(store, resource, target);
                store.append(resource, key, target, command);
            }
            default -> throw new IllegalStateException("PICKUP_" + decision.name());
        }
        // A write count cannot prove that the original key and the exact reviewed operation were saved.
        var saved = PickupCommandHistory.retry(store, resource, key, target, command);
        if (saved instanceof PickupCommandHistory.Original original) return original.receipt();
        throw unavailable();
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_COMMAND_UNAVAILABLE"); }

    public static Decision review(PickupRequestReads orders, Source source, Object resource,
                                  Target target, Command command) {
        if (orders == null || source == null || resource == null || target == null || command == null)
            return Decision.UNAVAILABLE;
        requireAccess(source, resource, target);
        var result = orders.currentForCollection(source, target.request(), view -> {
            if (view == null) return Decision.UNAVAILABLE;
            requireAccess(source, resource, target);
            view.requireCurrent(resource);
            var facts = view.result();
            Decision checked = Decision.UNAVAILABLE;
            if (facts instanceof PickupRequestReads.Current current) {
                var live = current.snapshot();
                if (!target.request().equals(live.request()) || !target.station().equals(live.station()))
                    checked = Decision.STALE;
                else {
                    var open = source.lockOpen(resource, target);
                    requireAccess(source, resource, target);
                    view.requireCurrent(resource);
                    checked = check(source, view, resource, target, live, open, command);
                }
            }
            view.requireCurrent(resource);
            requireAccess(source, resource, target);
            return checked;
        });
        requireAccess(source, resource, target);
        return result == null ? Decision.UNAVAILABLE : result;
    }

    private static void requireAccess(Source source, Object resource, Target target) {
        source.requireCourier(resource, target);
        source.requireCurrent(resource, COLLECTION, target.request(), target.station().id());
    }

    private static Decision check(Source source, PickupRequestReads.View view, Object resource, Target target,
                                  Snapshot live, Open open, Command command) {
        if (open == null || open.scans() == null || open.serverTime() == null || open.startedAt() == null
                || open.possession() == null || open.possession() == Possession.UNAVAILABLE)
            return Decision.UNAVAILABLE;
        if (!target.equals(open.active()) || !live.equals(open.assigned())) return Decision.STALE;
        if (open.possession() != Possession.VERIFIED_UNHELD) return Decision.CUSTODY_CONFLICT;
        if (open.startedAt().isBefore(live.slot().start()) || open.serverTime().isBefore(open.startedAt())
                || !open.serverTime().isBefore(live.slot().end())) return Decision.OUTSIDE_WINDOW;

        var remaining = new HashSet<>(live.parcels());
        var ids = new HashSet<UUID>();
        for (var scan : open.scans()) {
            if (!scan.matches(target, open.startedAt(), open.serverTime())
                    || !ids.add(scan.id()) || !remaining.remove(scan.parcel())) return Decision.UNAVAILABLE;
        }
        // Stored observations must still match the original Booking. Never rebuild a scan from an ID.
        if (command instanceof Confirm && remaining.isEmpty()) {
            for (var scan : open.scans()) {
                try {
                    source.requireRecordedCollectionScan(view, resource, scan);
                    view.requireCurrent(resource);
                } catch (IllegalArgumentException mismatch) {
                    if (!"PICKUP_SCAN_MISMATCH".equals(mismatch.getMessage())) throw mismatch;
                    return Decision.UNAVAILABLE;
                }
            }
        }
        return switch (command) {
            case Scan scan -> {
                if (scan.expected() == null || !live.parcels().contains(scan.expected())
                        || scan.barcode() == null || scan.barcode().isBlank()) yield Decision.UNKNOWN_LABEL;
                try {
                    view.requireCollectionScan(resource, scan.expected(), scan.barcode());
                } catch (IllegalArgumentException mismatch) {
                    if (!"PICKUP_SCAN_MISMATCH".equals(mismatch.getMessage())) throw mismatch;
                    yield Decision.UNKNOWN_LABEL;
                }
                yield remaining.contains(scan.expected()) ? Decision.RECORD_SCAN : Decision.DUPLICATE;
            }
            case Confirm confirm -> confirm.received() && remaining.isEmpty()
                    && ids.size() == confirm.scanIds().size() && ids.equals(new HashSet<>(confirm.scanIds()))
                    ? Decision.RECORD_COLLECTION : Decision.INCOMPLETE;
            case Fail failure -> failure.reason() == null ? Decision.INCOMPLETE : Decision.RECORD_FAILURE;
        };
    }

    private static boolean missing(UUID id) { return id == null || id.equals(new UUID(0, 0)); }
}
