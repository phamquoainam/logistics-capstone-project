package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.None;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ParcelFact;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.Present;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * BC-077 physical comparison only. The caller must resolve a current, explicitly designated
 * handback and its failed attempts under lock. A review decision, the delivery pool and
 * an archived outbound receipt cannot supply present Courier possession.
 */
public final class StationHandback {
    private StationHandback() {}

    public enum Result {
        UNAVAILABLE, WRONG_STATION, STALE_CONFIRMATION, DELIVERY_CONFLICT,
        CUSTODY_CHANGED, SCAN_MISMATCH, SCAN_CANDIDATE, EXACT_SET
    }

    /** The assignment may be a reattempt. Release movement and holder version stay original. */
    public record Expected(Item released, UUID releaseMovementId, UUID failedAttemptId,
                           long attemptRevision, ActiveAssignment assignment) {
        public Expected {
            if (released == null || released.custodyVersion() < 2 || !valid(releaseMovementId)
                    || !valid(failedAttemptId) || attemptRevision < 1 || assignment == null)
                throw new IllegalArgumentException("HANDBACK_ITEM_INVALID");
        }
    }

    /** Only the designated failed subset, never all members of the original outbound load. */
    public record Request(UUID id, long version, UUID stationId, UUID shipmentId, UUID courierId,
                          List<Expected> items) {
        public Request {
            if (!valid(id) || version < 1 || !valid(stationId) || !valid(shipmentId) || !valid(courierId)
                    || items == null || items.isEmpty()) throw new IllegalArgumentException("HANDBACK_INVALID");
            items = List.copyOf(items);
            var parcels = new HashSet<UUID>();
            var attempts = new HashSet<UUID>();
            for (var item : items) {
                var binding = item.released().binding();
                if (!stationId.equals(item.assignment().siteId()) || !courierId.equals(item.assignment().courierId())
                        || !shipmentId.equals(binding.shipmentId()) || !parcels.add(binding.parcelId())
                        || !attempts.add(item.failedAttemptId()))
                    throw new IllegalArgumentException("HANDBACK_SET_INVALID");
            }
            items = items.stream().sorted(Comparator.comparing(item -> item.released().binding().parcelId())).toList();
        }
    }

    public record Confirmation(UUID id, Request request, UUID courierId, Instant confirmedAt) {}

    /** Read each parcel at the current holder, not through a Station-held inventory projection. */
    public record Current(ParcelFact delivery, UUID courierId, UUID movementId, Item held) {}

    public record Scan(UUID id, UUID confirmationId, UUID stationId, UUID clerkId, Binding binding,
                       Instant scannedAt, String labelSha256) {
        @Override public String toString() { return "HandbackScan[redacted]"; }
    }

    /** Reconcile again at Station confirmation. EXACT_SET grants no right to write or release. */
    public static Result compare(UUID stationId, UUID clerkId, Request current, Confirmation confirmation,
                                 List<Current> observations, List<Scan> scans, Instant observedAt) {
        return compare(stationId, clerkId, current, confirmation, observations, scans, observedAt, null);
    }

    /** A candidate still needs the Orders label check. It can never complete a receipt. */
    public static Result inspectNext(UUID stationId, UUID clerkId, Request current, Confirmation confirmation,
                                     List<Current> observations, List<Scan> scans, Instant observedAt, Binding expected) {
        if (expected == null) return Result.UNAVAILABLE;
        return compare(stationId, clerkId, current, confirmation, observations, scans, observedAt, expected);
    }

    private static Result compare(UUID stationId, UUID clerkId, Request current, Confirmation confirmation,
                                  List<Current> observations, List<Scan> scans, Instant observedAt, Binding pending) {
        if (observations == null) return Result.UNAVAILABLE;
        var mismatch = headerMismatch(stationId, clerkId, current, confirmation, scans, observedAt);
        if (mismatch != null) return mismatch;

        var remaining = new HashMap<Binding, Expected>();
        for (var item : current.items()) remaining.put(item.released().binding(), item);
        for (var observation : observations) {
            if (observation == null || observation.delivery() == null || observation.held() == null)
                return Result.UNAVAILABLE;
            var fact = observation.delivery();
            var item = remaining.remove(fact.binding());
            if (item == null || !(fact.terminalDelivery() instanceof None<?>)
                    || !(fact.assignment() instanceof Present<?> active) || !item.assignment().equals(active.value()))
                return Result.DELIVERY_CONFLICT;
            if (!current.courierId().equals(observation.courierId())
                    || !item.releaseMovementId().equals(observation.movementId())
                    || !item.released().equals(observation.held())) return Result.CUSTODY_CHANGED;
        }
        if (!remaining.isEmpty()) return Result.UNAVAILABLE;

        return compareScans(stationId, clerkId, current, confirmation, scans, observedAt, pending);
    }

    /** Immutable Station movement, with failure, assignment and original release in the confirmation. */
    public record Received(UUID scanId, Binding parcel, long before, long after) {}
    public record Receipt(UUID id, UUID commandKey, UUID movementId, UUID clerkId,
                          Confirmation confirmation, Instant confirmedAt, List<Received> items) {
        public Receipt { items = List.copyOf(items); }
    }

    /**
     * Compare a historical Station result with the original locked confirmation and persisted scans.
     * The caller still checks current confirm rights. Never require a current Courier holder here,
     * or use a successful comparison as authorization for another movement or a sender return.
     */
    public static boolean matchesReceipt(UUID station, UUID clerk, UUID key, Confirmation original,
                                         List<Scan> scans, Receipt receipt) {
        if (receipt == null || original == null || !valid(key) || !key.equals(receipt.commandKey())
                || !valid(receipt.id()) || !valid(receipt.movementId()) || receipt.id().equals(receipt.movementId())
                || !valid(clerk)
                || !clerk.equals(receipt.clerkId()) || !original.equals(receipt.confirmation())) return false;
        var request = original.request();
        var at = receipt.confirmedAt();
        if (headerMismatch(station, clerk, request, original, scans, at) != null
                || compareScans(station, clerk, request, original, scans, at, null) != Result.EXACT_SET
                || receipt.items().size() != scans.size()) return false;

        var versions = new HashMap<Binding, Long>();
        for (var item : request.items()) {
            if (receipt.movementId().equals(item.releaseMovementId())) return false;
            versions.put(item.released().binding(), item.released().custodyVersion());
        }
        var scanned = new HashMap<UUID, Binding>();
        for (var scan : scans) scanned.put(scan.id(), scan.binding());
        for (var item : receipt.items()) {
            if (item.parcel() == null || !item.parcel().equals(scanned.remove(item.scanId()))
                    || !Long.valueOf(item.before()).equals(versions.remove(item.parcel()))
                    || item.before() == Long.MAX_VALUE || item.after() != item.before() + 1) return false;
        }
        return scanned.isEmpty() && versions.isEmpty();
    }

    private static Result headerMismatch(UUID stationId, UUID clerkId, Request current, Confirmation confirmation,
                                   List<Scan> scans, Instant observedAt) {
        if (!valid(stationId) || !valid(clerkId) || current == null || confirmation == null
                || !valid(confirmation.id()) || confirmation.confirmedAt() == null
                || observedAt == null || confirmation.confirmedAt().isAfter(observedAt)
                || scans == null) return Result.UNAVAILABLE;
        if (!stationId.equals(current.stationId())) return Result.WRONG_STATION;
        if (!current.equals(confirmation.request()) || !current.courierId().equals(confirmation.courierId())
                || clerkId.equals(current.courierId())) return Result.STALE_CONFIRMATION;
        return null;
    }

    private static Result compareScans(UUID stationId, UUID clerkId, Request current, Confirmation confirmation,
                                       List<Scan> scans, Instant observedAt, Binding pending) {
        var unscanned = new HashSet<Binding>();
        for (var item : current.items()) unscanned.add(item.released().binding());
        var scanIds = new HashSet<UUID>();
        for (var scan : scans) {
            if (scan == null || !valid(scan.id()) || !scanIds.add(scan.id())
                    || scan.labelSha256() == null || !scan.labelSha256().matches("[0-9a-f]{64}")
                    || scan.scannedAt() == null || scan.scannedAt().isBefore(confirmation.confirmedAt())
                    || scan.scannedAt().isAfter(observedAt)
                    || !confirmation.id().equals(scan.confirmationId()) || !stationId.equals(scan.stationId())
                    || !clerkId.equals(scan.clerkId()) || !unscanned.remove(scan.binding()))
                return Result.SCAN_MISMATCH;
        }
        if (pending != null) return unscanned.contains(pending) ? Result.SCAN_CANDIDATE : Result.SCAN_MISMATCH;
        return unscanned.isEmpty() ? Result.EXACT_SET : Result.SCAN_MISMATCH;
    }

    private static boolean valid(UUID id) {
        return id != null && (id.getLeastSignificantBits() != 0 || id.getMostSignificantBits() != 0);
    }
}
