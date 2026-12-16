package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.PickupAddress;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.time.OffsetDateTime;
import java.util.HashSet;

/** Current tasks and personal handovers. No projection authorizes a command. */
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

    enum HandoverState { PENDING, RECEIVED }
    record Handover(UUID assignmentId, long assignmentVersion, UUID stationId, List<UUID> parcelIds,
                    String collectedAt, UUID receiptId, String receivedAt) {
        public Handover {
            var zero = new UUID(0, 0);
            if (assignmentId == null || zero.equals(assignmentId) || assignmentVersion < 1
                    || stationId == null || zero.equals(stationId) || parcelIds == null || parcelIds.isEmpty()
                    || parcelIds.stream().anyMatch(p -> p == null || zero.equals(p))
                    || zero.equals(receiptId) || (receiptId == null) != (receivedAt == null))
                throw invalid();
            parcelIds = List.copyOf(parcelIds);
            try {
                var collected = OffsetDateTime.parse(collectedAt).toInstant();
                collectedAt = collected.toString();
                if (receivedAt != null) {
                    var received = OffsetDateTime.parse(receivedAt).toInstant();
                    if (received.isBefore(collected)) throw invalid();
                    receivedAt = received.toString();
                }
            } catch (java.time.DateTimeException | NullPointerException malformed) { throw invalid(); }
        }
        @Override public String toString() { return "PickupHandover[redacted]"; }
    }
    record Handovers(List<Handover> items, UUID nextAfter) {
        public Handovers { items = List.copyOf(items); }
        public void verify(UUID site, HandoverState state, UUID after, int limit) {
            if (site == null || state == null || limit < 1 || limit > 50 || items.size() > limit) throw invalid();
            var previous = after;
            var seen = new HashSet<UUID>();
            var receipts = new HashSet<UUID>();
            for (var item : items) {
                if (!site.equals(item.stationId()) || (state == HandoverState.RECEIVED) != (item.receiptId() != null)
                        || item.receiptId() != null && !receipts.add(item.receiptId())
                        || previous != null && previous.toString().compareTo(item.assignmentId().toString()) >= 0
                        || item.parcelIds().stream().anyMatch(id -> !seen.add(id))) throw invalid();
                previous = item.assignmentId();
            }
            if (nextAfter != null && (items.size() != limit || !nextAfter.equals(previous))) throw invalid();
        }
        @Override public String toString() { return "PickupHandovers[redacted]"; }
    }
    private static IllegalStateException invalid() { return new IllegalStateException("PICKUP_HANDOVER_UNAVAILABLE"); }
    default Handovers handovers(DeliveryAssignments.CourierAccess access, UUID site, HandoverState state, UUID after, int limit) {
        throw invalid();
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
