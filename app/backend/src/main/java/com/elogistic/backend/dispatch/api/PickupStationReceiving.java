package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Station Pickup within the admitted Operations transaction. No client-supplied actor or Tracking authority. */
public interface PickupStationReceiving {
    record Selection(Ref station, Ref request, Ref assignment, Ref attempt, UUID proofId) {
        public Selection {
            if (station == null || request == null || assignment == null || attempt == null
                    || proofId == null || proofId.equals(new UUID(0, 0)))
                throw new IllegalArgumentException("PICKUP_SELECTION_INVALID");
        }
    }
    record Batch(Selection selection, UUID shipmentId, UUID courierId, Instant recordedAt, int expected, int scanned) {}
    record Page(List<Batch> items, UUID nextAfter) {
        public Page { items = List.copyOf(items); }
    }
    record Item(UUID parcelId, UUID scanId, Instant observedAt) {}
    record Detail(Batch batch, List<Item> parcels, boolean canConfirm) {
        public Detail { parcels = List.copyOf(parcels); }
    }

    /** Only determinate business rejections. Lack of evidence remains unavailable. */
    enum Reason { UNEXPECTED_SCAN, DUPLICATE_SCAN, MISSING_SCAN, STATE_CONFLICT, PRECONDITION_STALE }
    final class Rejected extends IllegalStateException {
        private final Reason reason;
        public Rejected(Reason reason) { super(reason.name()); this.reason = reason; }
        public Reason reason() { return reason; }
    }

    /** Historical results never assert who holds a parcel now. */
    sealed interface Result permits Scanned, Receipt {}
    record Scanned(UUID scanId, Binding parcel, Instant observedAt) implements Result {}
    record Receipt(UUID receiptId, UUID proofId, UUID shipmentId, long stationVersion,
                   Instant confirmedAt, int parcelCount) implements Result {}

    /** Dispatch opens this one-shot request lock only after validating the clerk's write scope. */
    interface Write extends OpsAccess, PickupAssignmentHistory.Change, PickupRequestReads.Access {}
    interface Confirmation extends Write, PilotHandling.PickupConfirmation {}

    Page pending(OpsAccess clerk, UUID site, UUID after, int limit);
    Detail detail(OpsAccess clerk, UUID site, UUID proofId);
    Receipt receipt(OpsAccess clerk, UUID site, UUID proofId);
    Scanned scan(Write clerk, UUID key, Selection selected, Binding parcel, String barcode);
    Receipt confirm(Confirmation clerk, UUID key, Selection selected, List<UUID> scanIds);
    Result recover(OpsAccess clerk, UUID key, Selection selected);
}
