package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * Compares an already resolved Station scan with the booked load and the committed Pickup.
 * A match describes these inputs only. The receiving workflow still owns site admission,
 * current source locks, idempotency and the physical custody transition.
 */
public final class PickupInboundReconciliation {
    private PickupInboundReconciliation() {}

    public enum Result {
        SOURCE_UNAVAILABLE, DIFFERENT_STATION, STALE_PICKUP, CUSTODY_MISMATCH,
        UNEXPECTED_SCAN, DUPLICATE_SCAN, MISSING_SCAN, SCAN_MATCH, EXACT_SET
    }

    public record Revision(UUID id, long version) {
        private boolean valid() { return present(id) && version > 0; }
    }

    /** Compared with the same facts captured at pickup, never supplied by the scanner. */
    public record Handoff(Revision request, Revision assignment, UUID shipmentId,
                          UUID courierId, UUID receivingStationId) {
        private boolean valid() {
            return request != null && request.valid() && assignment != null && assignment.valid()
                    && present(shipmentId) && present(courierId) && present(receivingStationId);
        }
    }

    /** Version of the holder immediately after pickup, or the current version when read back. */
    public record Held(Binding parcel, UUID courierId, long custodyVersion) {}

    public record Collected(UUID proofId, Handoff handoff, List<Held> parcels) {
        public Collected { parcels = List.copyOf(parcels); }
    }

    /** Server-side binding shared by the actual Station scans and their confirmation. */
    public record Receiving(UUID proofId, UUID stationId, UUID actorId) {
        public boolean valid() { return present(proofId) && present(stationId) && present(actorId); }
    }

    /** Keep the original input for the Orders check. Never derive it from the resolved parcel or log it. */
    public record StationScan(UUID id, Receiving receiving, Binding parcel, Instant observedAt, String barcode) {
        /** History need not disclose labels. Such a row is never sufficient for live confirmation. */
        public StationScan(UUID id, Receiving receiving, Binding parcel, Instant observedAt) {
            this(id, receiving, parcel, observedAt, null);
        }

        @Override public String toString() { return "StationScan[redacted]"; }
    }

    /**
     * Resolve the selected scan IDs under the current actor before calling. An exact parcel
     * set alone cannot show that the clerk scanned this pickup. Re-read current sources
     * under the transaction locks even when a preview already matched.
     */
    public static Result forConfirmation(Receiving receiving, Handoff current, List<Binding> booked,
                                         Collected collected, List<Held> currentHolders, List<StationScan> scans) {
        if (currentHolders == null) return Result.SOURCE_UNAVAILABLE;
        return checkScans(receiving, current, booked, collected, currentHolders, scans);
    }

    private static Result checkScans(Receiving receiving, Handoff current, List<Binding> booked,
                                     Collected collected, List<Held> currentHolders, List<StationScan> scans) {
        if (receiving == null || !receiving.valid() || collected == null || !present(collected.proofId())
                || scans == null) return Result.SOURCE_UNAVAILABLE;
        if (!receiving.proofId().equals(collected.proofId())) return Result.STALE_PICKUP;
        var ids = new HashSet<UUID>();
        for (var scan : scans) {
            if (scan == null || !present(scan.id()) || scan.observedAt() == null || scan.parcel() == null
                    || scan.receiving() == null || !scan.receiving().valid()) return Result.SOURCE_UNAVAILABLE;
            if (!receiving.equals(scan.receiving())) return Result.UNEXPECTED_SCAN;
            if (!ids.add(scan.id())) return Result.DUPLICATE_SCAN;
        }
        // Pickup establishes the first holder. A later return to the same Courier is a different leg.
        if (collected.parcels().stream().anyMatch(item -> item.custodyVersion() != 1))
            return Result.CUSTODY_MISMATCH;
        return checkLoad(receiving.stationId(), current, booked, collected, currentHolders,
                scans.stream().map(StationScan::parcel).toList());
    }

    /** A committed scan is one observation, even if it happens to be the last parcel. */
    public static boolean matchesRecordedScan(Receiving original, Collected collected, List<Binding> booked,
                                              StationScan scan) {
        if (collected == null || scan == null) return false;
        var result = checkScans(original, collected.handoff(), booked, collected, null, List.of(scan));
        return result == Result.EXACT_SET || result == Result.MISSING_SCAN;
    }

    public record ReceivedItem(UUID scanId, Binding parcel, long previousVersion, long currentVersion) {}
    public record Receipt(UUID id, UUID movementId, Receiving receiving, Handoff handoff,
                          Instant confirmedAt, List<ReceivedItem> items) {
        public Receipt { items = List.copyOf(items); }
    }

    /**
     * Cross-check a persisted receipt against its original locked facts, including on recovery.
     * Neither current authorization nor present possession can be inferred from this history.
     */
    public static boolean matchesReceipt(Receipt receipt, Receiving original, Collected collected,
                                         List<Binding> booked, List<StationScan> originalScans) {
        if (receipt == null || !present(receipt.id()) || !present(receipt.movementId())
                || receipt.confirmedAt() == null || original == null || !original.equals(receipt.receiving())
                || collected == null || originalScans == null || originalScans.size() != receipt.items().size()
                || checkScans(original, receipt.handoff(), booked, collected, null,
                        originalScans) != Result.EXACT_SET) return false;

        var scanned = new HashMap<UUID, Binding>();
        for (var scan : originalScans) {
            if (scan.observedAt().isAfter(receipt.confirmedAt())) return false;
            scanned.put(scan.id(), scan.parcel());
        }
        for (var item : receipt.items()) {
            if (item.previousVersion() != 1 || item.currentVersion() != 2 || item.parcel() == null
                    || !item.parcel().equals(scanned.remove(item.scanId()))) return false;
        }
        return scanned.isEmpty();
    }

    public static Result compare(UUID admittedStation, Handoff current, List<Binding> booked,
                                 Collected collected, List<Held> currentHolders, List<Binding> scans) {
        if (currentHolders == null) return Result.SOURCE_UNAVAILABLE;
        return checkLoad(admittedStation, current, booked, collected, currentHolders, scans);
    }

    // A historical receipt has no live-holder requirement. Both live entry points require this source.
    private static Result checkLoad(UUID admittedStation, Handoff current, List<Binding> booked,
                                    Collected collected, List<Held> currentHolders, List<Binding> scans) {
        if (!present(admittedStation) || current == null || !current.valid()
                || booked == null || booked.isEmpty() || collected == null || !present(collected.proofId())
                || collected.handoff() == null || !collected.handoff().valid()
                || scans == null) {
            return Result.SOURCE_UNAVAILABLE;
        }
        if (!current.receivingStationId().equals(admittedStation)) return Result.DIFFERENT_STATION;
        if (!current.equals(collected.handoff())) return Result.STALE_PICKUP;

        var expected = new HashSet<Binding>();
        for (var parcel : booked) {
            if (parcel == null || !present(parcel.parcelId())
                    || !current.shipmentId().equals(parcel.shipmentId()) || !expected.add(parcel)) {
                return Result.SOURCE_UNAVAILABLE;
            }
        }

        // Check each version by parcel, not by list position or by comparing the load sizes alone.
        var remaining = new HashMap<Binding, Held>();
        for (var item : collected.parcels()) {
            if (!expected.contains(item.parcel()) || !current.courierId().equals(item.courierId())
                    || item.custodyVersion() < 1 || remaining.putIfAbsent(item.parcel(), item) != null) {
                return Result.STALE_PICKUP;
            }
        }
        if (remaining.size() != expected.size()) return Result.STALE_PICKUP;
        if (currentHolders != null) {
            for (var holder : currentHolders) {
                if (holder == null || !holder.equals(remaining.remove(holder.parcel()))) {
                    return Result.CUSTODY_MISMATCH;
                }
            }
            if (!remaining.isEmpty()) return Result.CUSTODY_MISMATCH;
        }

        var seen = new HashSet<Binding>();
        for (var scan : scans) {
            if (!expected.contains(scan)) return Result.UNEXPECTED_SCAN;
            if (!seen.add(scan)) return Result.DUPLICATE_SCAN;
        }
        return seen.size() == expected.size() ? Result.EXACT_SET : Result.MISSING_SCAN;
    }

    private static boolean present(UUID id) {
        return id != null && (id.getMostSignificantBits() != 0 || id.getLeastSignificantBits() != 0);
    }
}
