package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.StationParcelReads.Binding;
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
        UNEXPECTED_SCAN, DUPLICATE_SCAN, MISSING_SCAN, EXACT_SET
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

    public static Result compare(UUID admittedStation, Handoff current, List<Binding> booked,
                                 Collected collected, List<Held> currentHolders, List<Binding> scans) {
        if (!present(admittedStation) || current == null || !current.valid()
                || booked == null || booked.isEmpty() || collected == null || !present(collected.proofId())
                || collected.handoff() == null || !collected.handoff().valid()
                || currentHolders == null || scans == null) {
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
        for (var holder : currentHolders) {
            if (holder == null || !holder.equals(remaining.remove(holder.parcel()))) {
                return Result.CUSTODY_MISMATCH;
            }
        }
        if (!remaining.isEmpty()) return Result.CUSTODY_MISMATCH;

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
