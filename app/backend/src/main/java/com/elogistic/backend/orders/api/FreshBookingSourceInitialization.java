package com.elogistic.backend.orders.api;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Workflow hook for the approved two-source baseline, not an HTTP or historical writer. */
public interface FreshBookingSourceInitialization {
    record OriginalBooking(UUID shipmentId, UUID operationKey, List<StationParcelReads.Binding> bindings) {
        public OriginalBooking {
            id(shipmentId); id(operationKey); bindings = List.copyOf(bindings);
            var parcels = new HashSet<UUID>();
            if (bindings.isEmpty()) throw new IllegalArgumentException("FRESH_BOOKING_EXACT_SET_REQUIRED");
            for (var binding : bindings) {
                Objects.requireNonNull(binding); id(binding.parcelId()); id(binding.shipmentId());
                if (!shipmentId.equals(binding.shipmentId()) || !parcels.add(binding.parcelId()))
                    throw new IllegalArgumentException("FRESH_BOOKING_EXACT_SET_REQUIRED");
            }
        }
    }
    interface Access {
        /** Orders issues this short-lived proof from the original fresh receipt transaction. */
        void requireCurrent(Object physicalTransactionResource);
        /** Verify exact original operation, Shipment and complete canonical Parcel set. */
        void requireOriginal(OriginalBooking booking);
    }

    /**
     * Invoked only immediately after a new original Personal/Business receipt,
     * never replay or a read. The workflow delegates to the owning Dispatch
     * initializer via its public API on the same transaction; any failure rolls
     * back Booking, receipt, V69 and both new source baselines together.
     * Public Access expires on return. Each owner registers its private retained
     * policy/source checks through commit without calling expired public proofs.
     */
    void initialize(Access access, OriginalBooking booking);

    private static void id(UUID value) {
        if (value == null || value.equals(new UUID(0, 0)))
            throw new IllegalArgumentException("FRESH_BOOKING_ID_REQUIRED");
    }
}
