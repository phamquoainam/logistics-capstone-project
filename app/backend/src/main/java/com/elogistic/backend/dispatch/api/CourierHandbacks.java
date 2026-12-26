package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** BC-077. Only existing, authorized Orders designations. A Courier acknowledgement
 * is not a Station receipt. No method creates a designation or transfers custody. */
public interface CourierHandbacks {
    int PAGE_SIZE = 10;

    /** Workflow retains the authoritative non-COD Booking and released-parcel checks. */
    @FunctionalInterface
    interface Booking {
        void requireNonCod(CourierAccess actor, Object resource,
                com.elogistic.backend.orders.api.FailedDeliveryReads.Release release,
                Runnable current, Runnable verifyReleased);
    }

    record Parcel(UUID parcelId, UUID assignmentId, long assignmentVersion) {
        public Parcel {
            id(parcelId);
            id(assignmentId);
            version(assignmentVersion);
        }
        @Override public String toString() { return "HandbackParcel[redacted]"; }
    }

    record Selection(UUID stationId, long stationVersion, UUID requestId, long requestVersion, List<Parcel> parcels) {
        public Selection {
            id(stationId);
            id(requestId);
            version(stationVersion);
            if (requestVersion != 1) throw new IllegalArgumentException();
            parcels = List.copyOf(parcels);
            var ids = new HashSet<UUID>();
            if (parcels.isEmpty() || parcels.stream().anyMatch(p -> !ids.add(p.parcelId())))
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "HandbackSelection[redacted]"; }
    }

    /** Only the last disclosed request may be returned as the next cursor.
     * Filtered candidates never cross the Dispatch boundary. */
    record Page(List<Selection> items, UUID nextAfter) {
        public Page {
            items = List.copyOf(items);
            if (items.size() > PAGE_SIZE || (nextAfter != null &&
                    (items.size() != PAGE_SIZE || !nextAfter.equals(items.getLast().requestId()))))
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "HandbackPage[redacted]"; }
    }

    record Receipt(Selection original, UUID confirmationId, Instant confirmedAt) {
        public Receipt {
            Objects.requireNonNull(original);
            id(confirmationId);
            Objects.requireNonNull(confirmedAt);
        }
        @Override public String toString() { return "CourierConfirmation[redacted]"; }
    }

    /** Revalidate the actor, pending state, assignment, custody and non-COD for each row up to commit. */
    Page pending(CourierAccess actor, UUID stationId, UUID after);
    /** Resolve and compare the complete server designation inside the current transaction. */
    Receipt confirm(CourierAccess actor, Selection original, UUID key);
    /** Read only the immutable confirmation for this key and selection. Never call confirm on a miss. */
    Receipt recover(CourierAccess actor, Selection original, UUID key);

    private static void id(UUID value) {
        if (value == null || value.equals(new UUID(0, 0))) throw new IllegalArgumentException();
    }
    private static void version(long value) {
        if (value < 1 || value > 9_007_199_254_740_991L) throw new IllegalArgumentException();
    }
}
