package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Station discovery under current read authority. Counts are for this clerk only.
 * Even a fully scanned detail must go through the locked command review before receipt.
 */
public interface PickupReceivingInbox {
    record Batch(Target target, UUID shipmentId, UUID courierId, Instant recordedAt, int expected, int scanned) {}
    record Page(List<Batch> items, UUID nextAfter) {
        public Page { items = List.copyOf(items); }
    }
    record Parcel(Binding parcel, UUID scanId, Instant observedAt) {}
    record Detail(Batch batch, List<Parcel> parcels, boolean canConfirm) {
        public Detail(Batch batch, List<Parcel> parcels) { this(batch, parcels, false); }
        public Detail { parcels = List.copyOf(parcels); }
    }
    /** Station-wide historical evidence. No actor-specific command data or current custody claim. */
    record ReceiptSummary(UUID receiptId, UUID proofId, UUID shipmentId, long stationVersion,
                          Instant confirmedAt, int parcelCount) {}

    Page pendingPickups(OpsAccess ops, UUID site, UUID after, int limit);
    Detail pickupDetail(OpsAccess ops, UUID site, UUID proofId);
    ReceiptSummary pickupReceipt(OpsAccess ops, UUID site, UUID proofId);
}
