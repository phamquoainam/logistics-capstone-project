package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Minimal Orders facts, not Inventory authority or an HTTP DTO. No automatic runtime wiring. */
public interface StationParcelReads {
    interface Access {
        /**
         * Workflow verifies issued Operations authority on this actual ConnectionHolder.
         * Bounded OPS-07.a get reuse also permits a genuinely admitted assigned COURIER
         * through Dispatch's live issued Trip view: current assignment, both endpoint
         * SITE_READ/finite LINEHAUL_TRIP_READ, exact sealed set and original-site
         * custody, before first-leg handover. Actor IDs/no-op callbacks are not proof.
         */
        void requireCurrent(Object physicalTransactionResource);
        /** Dispatch must verify this exact parcel/shipment is currently held at the admitted site. */
        void requireHeld(Binding binding);
    }
    record Binding(UUID parcelId, UUID shipmentId) {}
    record Parcel(UUID parcelId, UUID shipmentId, String barcode, String parcelState,
                  String handlingState, long handlingVersion) {}
    /**
     * At most100 distinct Dispatch-held bindings; preserve input order or fail the whole read.
     * The bounded assigned-Driver caller may get only its authorized Trip bindings;
     * current Dispatch custody is independently verified, never inferred from S1 metadata.
     * No PDF, owner/contact/price/Organization data or post-handover authority is implied.
     */
    List<Parcel> get(Access access, List<Binding> bindings);
    /**
     * Canonical exact barcode only; a located reference is rechecked by Dispatch before return.
     * The OPS-07.a assigned-Driver reuse above does not authorize arbitrary resolve/enumeration.
     */
    Optional<Binding> resolve(Access access, String barcode);
}
