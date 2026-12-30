package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.UUID;

/** Minimal immutable Booking price facts for a Finance-authorized obligation, never customer contact data. */
public interface BookingChargeFacts {
    interface Access { void requireCurrent(Object physicalTransactionResource); }
    /** Workflow derives every value from the admitted Finance row, not an HTTP body or cursor. */
    record Binding(UUID shipmentId, String ownerType, UUID organizationId, UUID facilityId, UUID quoteId, long amountVnd) {}
    record Line(int parcelNumber, long actualGrams, long chargeableGrams, long feeVnd) {}
    record Snapshot(String shipmentCode, UUID quoteId, String tariffVersion, UUID contractId,
                    Long contractVersion, List<Line> feeLines, long totalVnd, String taxTreatment) {
        public Snapshot { feeLines = List.copyOf(feeLines); }
        @Override public String toString() { return "BookingChargeSnapshot[redacted]"; }
    }
    /** Only an effective whole-shipment pre-service cancellation, never a request. */
    boolean cancelledBeforeService(Access access, Binding binding);
    Snapshot get(Access access, Binding binding);
}
