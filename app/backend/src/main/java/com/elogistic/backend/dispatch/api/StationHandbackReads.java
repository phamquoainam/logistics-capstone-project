package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** T14 prerequisite only. A receipt alone never authorizes a return or a custody change. */
public interface StationHandbackReads {
    record Expected(UUID parcelId, Revision designation) {
        public Expected {
            id(parcelId);
            Objects.requireNonNull(designation);
        }
        @Override public String toString() { return "ExpectedHandback[redacted]"; }
    }

    /** Issued from the locked Orders action revision. Never accept this selection from a request body. */
    record Selection(Revision action, UUID shipmentId, List<Expected> parcels) {
        public Selection {
            Objects.requireNonNull(action);
            id(shipmentId);
            parcels = List.copyOf(parcels);
            var ids = new HashSet<UUID>();
            if (parcels.isEmpty() || parcels.stream().anyMatch(item -> !ids.add(item.parcelId()))) throw invalid();
            parcels = parcels.stream().sorted(Comparator.comparing(Expected::parcelId)).toList();
        }
        @Override public String toString() { return "HandbackSelection[redacted]"; }
    }

    record Received(Binding parcel, Revision designation, UUID receiptId, Revision station,
                    UUID movementId, long custodyVersion, Instant confirmedAt) {
        public Received {
            Objects.requireNonNull(parcel);
            id(parcel.parcelId());
            id(parcel.shipmentId());
            Objects.requireNonNull(designation);
            Objects.requireNonNull(station);
            id(receiptId);
            id(movementId);
            // V95 items require previous_version >= 2, current_version = previous_version + 1.
            if (receiptId.equals(movementId) || custodyVersion < 3 || confirmedAt == null
                    || Instant.MIN.equals(confirmedAt) || Instant.MAX.equals(confirmedAt)) throw invalid();
        }
        @Override public String toString() { return "StationReceived[redacted]"; }
    }

    /** Workflow retains the OPS session, assignment and ORDER_RETURN_DECIDE on this action through commit. */
    interface Access {
        void requireCurrent(Object resource, Selection selection);
    }

    /** Valid only during work on the issuing thread and original physical transaction. */
    interface Proof {
        List<Received> requireCurrent(Object resource, Selection selection);
    }

    /**
     * Never call work on missing authority, incomplete evidence or changed custody. The provider must
     * retain independent guards through commit. No provider is registered by this contract.
     */
    <T> T withCurrent(Access access, Selection selection, Function<Proof,T> work);

    /** Current OPS session and exact case duty, including receipt recovery after approval.
     * Legacy readers never acquire decision authority by implementing physical reads. */
    default com.elogistic.backend.orders.api.ReturnApprovals.Duty requireDecisionDuty(Object resource,Revision action) {
        throw new IllegalStateException("RETURN_AUTHORITY_REQUIRED");
    }
    /** Existing T14_PLAN proof for the admitted planner, without issuing an operation permission. */
    default void requireReturnPlanning(Object resource,StationSorting.ReturnPlan plan) {
        throw new IllegalStateException("RETURN_AUTHORITY_REQUIRED");
    }

    private static void id(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("HANDBACK_SELECTION_INVALID"); }
}
