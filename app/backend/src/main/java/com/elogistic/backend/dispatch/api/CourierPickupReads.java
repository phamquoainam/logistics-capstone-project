package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.PickupAddress;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Open tasks only. Never persist this projection or use it to admit a command. */
public interface CourierPickupReads {
    record Summary(Ref assignment, UUID stationId, Slot slot, int parcelCount) {
        public Summary {
            Objects.requireNonNull(assignment);
            Objects.requireNonNull(slot);
            if (stationId == null || stationId.equals(new UUID(0, 0)) || parcelCount < 1)
                throw new IllegalStateException("PICKUP_SUMMARY_INVALID");
        }
    }

    record Page(List<Summary> items, UUID nextAfter) {
        public Page { items = List.copyOf(items); }
        public void verify(UUID after, int limit) {
            if (limit < 1 || limit > 50 || items.size() > limit) throw new IllegalStateException("PICKUP_PAGE_INVALID");
            UUID previous = after;
            for (var item : items) {
                UUID current = item.assignment().id();
                // PostgreSQL orders UUIDs by unsigned bytes.
                if (previous != null && previous.toString().compareTo(current.toString()) >= 0)
                    throw new IllegalStateException("PICKUP_PAGE_INVALID");
                previous = current;
            }
            if (nextAfter != null && (items.size() != limit || !nextAfter.equals(previous)))
                throw new IllegalStateException("PICKUP_CURSOR_INVALID");
        }
    }

    default Page list(DeliveryAssignments.CourierAccess access, UUID after, int limit) {
        throw new IllegalStateException("PICKUP_LIST_UNAVAILABLE");
    }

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
