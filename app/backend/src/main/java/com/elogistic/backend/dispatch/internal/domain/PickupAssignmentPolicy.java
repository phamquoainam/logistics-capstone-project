package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** DSP-02. Compare server observations only. No admission, custody or storage authority. */
public final class PickupAssignmentPolicy {
    private PickupAssignmentPolicy() {}

    public enum Result {
        UNAVAILABLE, OUTSIDE_SCOPE, CANCELLED, ALREADY_ASSIGNED, STALE_SELECTION,
        SLOT_EXPIRED, DIFFERENT_STATION, COURIER_UNAVAILABLE, ELIGIBLE
    }

    /** Explicit request and Dispatch observations. An absent row does not establish an empty pool. */
    public enum RequestState { OPEN, CANCELLED, ASSIGNED, INELIGIBLE }
    public enum AssignmentState { NONE, ACTIVE }

    public record Ref(UUID id, long version) {
        public Ref {
            requireId(id);
            if (version < 1) throw new IllegalArgumentException("PICKUP_VERSION_REQUIRED");
        }
    }

    public record Slot(Ref ref, Instant start, Instant end, ZoneId zone) {
        public Slot {
            Objects.requireNonNull(ref);
            Objects.requireNonNull(zone);
            if (!start.isBefore(end)) throw new IllegalArgumentException("PICKUP_SLOT_INVALID");
        }
    }

    /** Immutable selection issued for an explicit non-COD Pickup. No contact details or addresses. */
    public record Selection(Ref request, UUID bookingId, UUID shipmentId, Ref coverage, Ref station,
                            Slot slot, List<Binding> parcels) {
        public Selection {
            Objects.requireNonNull(request);
            requireId(bookingId);
            requireId(shipmentId);
            Objects.requireNonNull(coverage);
            Objects.requireNonNull(station);
            Objects.requireNonNull(slot);
            parcels = List.copyOf(parcels);
            if (parcels.isEmpty()) throw new IllegalArgumentException("PICKUP_EMPTY_LOAD");
            var ids = new HashSet<UUID>();
            for (var parcel : parcels) {
                requireId(parcel.parcelId());
                if (!shipmentId.equals(parcel.shipmentId()) || !ids.add(parcel.parcelId()))
                    throw new IllegalArgumentException("PICKUP_PARCEL_MISMATCH");
            }
            parcels = parcels.stream().sorted(java.util.Comparator.comparing(Binding::parcelId)).toList();
        }
    }

    /** Current Coverage result for the request, including every eligible receiving Station. */
    public record Coverage(Ref request, Ref decision, Slot slot, List<Ref> activeStations) {
        public Coverage { activeStations = List.copyOf(activeStations); }
    }

    /** Issued only for a currently eligible Courier with availability for this exact slot. */
    public record Availability(UUID courierId, Ref station, Slot slot) {}

    public record Current(String environment, boolean verifiedNonCodPickup, RequestState state,
                          AssignmentState assignment, Selection selection, Coverage coverage,
                          Availability availability, Instant serverNow) {}

    /** Re-read all inputs under the same resource locks through commit, including the first assignment. */
    public static Result check(Selection selected, UUID admittedStation, UUID chosenCourier, Current current) {
        if (current == null || current.state() == null || current.serverNow() == null
                || selected == null || !validId(admittedStation) || !validId(chosenCourier))
            return Result.UNAVAILABLE;
        if (!("LOCAL".equals(current.environment()) || "TEST".equals(current.environment()))
                || !current.verifiedNonCodPickup()) return Result.OUTSIDE_SCOPE;
        if (!admittedStation.equals(selected.station().id())) return Result.DIFFERENT_STATION;
        if (current.selection() == null) return Result.UNAVAILABLE;
        if (!selected.request().id().equals(current.selection().request().id())) return Result.STALE_SELECTION;
        if (current.state() == RequestState.CANCELLED) return Result.CANCELLED;
        if (current.state() == RequestState.INELIGIBLE) return Result.OUTSIDE_SCOPE;
        if (current.state() == RequestState.ASSIGNED || current.assignment() == AssignmentState.ACTIVE)
            return Result.ALREADY_ASSIGNED;
        if (current.state() != RequestState.OPEN || current.assignment() != AssignmentState.NONE)
            return Result.UNAVAILABLE;
        var coverage = current.coverage();
        if (coverage == null || coverage.activeStations().size() != 1
                || coverage.decision() == null || coverage.request() == null || coverage.slot() == null)
            return Result.UNAVAILABLE;
        if (!selected.equals(current.selection()) || !selected.request().equals(coverage.request())
                || !selected.coverage().equals(coverage.decision()) || !selected.slot().equals(coverage.slot()))
            return Result.STALE_SELECTION;
        if (!selected.station().equals(coverage.activeStations().getFirst())) return Result.DIFFERENT_STATION;
        if (!current.serverNow().isBefore(selected.slot().end())) return Result.SLOT_EXPIRED;
        var available = current.availability();
        if (available == null) return Result.UNAVAILABLE;
        if (!chosenCourier.equals(available.courierId()) || !selected.station().equals(available.station())
                || !selected.slot().equals(available.slot())) return Result.COURIER_UNAVAILABLE;
        return Result.ELIGIBLE;
    }

    private static boolean validId(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
    private static void requireId(UUID id) {
        if (!validId(id)) throw new IllegalArgumentException("PICKUP_ID_REQUIRED");
    }
}
