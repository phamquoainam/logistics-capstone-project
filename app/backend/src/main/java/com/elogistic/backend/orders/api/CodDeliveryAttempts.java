package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Pending;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.ReleasedProof;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Orders side of a single whole-Shipment delivery. Enter after the owning workflow
 * has locked Orders, the assignment and release. No client metadata grants authority. */
public interface CodDeliveryAttempts {
    record Load(UUID shipment, UUID site, UUID courier, Reference assignment, UUID movement,
                Map<UUID, Long> custody) {
        public Load {
            for (var id : java.util.List.of(shipment, site, courier, movement)) valid(id);
            Objects.requireNonNull(assignment);
            custody = Map.copyOf(custody);
            custody.keySet().forEach(CodDeliveryAttempts::valid);
            if (custody.isEmpty() || custody.values().stream().anyMatch(v -> v < 2))
                throw new IllegalArgumentException("COD_LOAD_INVALID");
        }
        @Override public String toString() { return "CodLoad[redacted]"; }
    }

    /** Stable precondition for the current set. It is not a delivery receipt. */
    record Attempt(UUID id, Load load, Map<UUID, UUID> pods) {
        public Attempt {
            valid(id);
            pods = Map.copyOf(pods);
            pods.values().forEach(CodDeliveryAttempts::valid);
            if (!pods.keySet().equals(load.custody().keySet())
                    || pods.values().stream().distinct().count() != pods.size())
                throw new IllegalArgumentException("COD_POD_SET_INVALID");
        }
        public long revision() { return 1; }
        @Override public String toString() { return "CodAttempt[redacted]"; }
    }

    interface Access {
        /** Current original native resource, exact released scope and approved COD policy.
         * Issuers retain private checks through transaction completion. */
        void requireCurrent(Object resource, String environment, Load load);
    }

    record Parcel(Pending pending, ReleasedProof release) {
        public Parcel {
            Objects.requireNonNull(pending);
            Objects.requireNonNull(release);
        }
        @Override public String toString() { return "CodParcel[redacted]"; }
    }

    interface Confirmation extends Access {
        /** Called only inside Finance's locked fresh collection. Check both explicit
         * acknowledgements, the exact obligation, current permissions and every POD. */
        Map<UUID, Parcel> requireConfirmed(Object resource, Attempt attempt, UUID obligation);
    }

    Attempt preview(Access access, Load load);
    void complete(Confirmation access, Attempt expected, UUID obligation);

    private static void valid(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("COD_ID_REQUIRED");
    }
}
