package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.PickupAddress;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Open tasks only. Never persist this projection or use it to admit a command. */
public interface CourierPickupReads {
    record Parcel(UUID parcelId, UUID scanId) {}
    record Detail(Ref assignment, UUID stationId, UUID shipmentId, Slot slot,
                  List<Parcel> parcels, PickupAddress pickupAddress) {
        public Detail {
            Objects.requireNonNull(assignment);
            Objects.requireNonNull(stationId);
            Objects.requireNonNull(shipmentId);
            Objects.requireNonNull(slot);
            parcels = List.copyOf(parcels);
            if (parcels.isEmpty()) throw new IllegalStateException("PICKUP_EMPTY_LOAD");
            Objects.requireNonNull(pickupAddress);
        }
        @Override public String toString() { return "PickupDetail[redacted]"; }
    }
    final class NotFound extends RuntimeException {
        public NotFound() { super("RESOURCE_NOT_FOUND"); }
    }

    Detail detail(DeliveryAssignments.CourierAccess access, UUID assignmentId);
}
