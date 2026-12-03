package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Minimal Orders facts, not Inventory authority or an HTTP DTO. No automatic runtime wiring. */
public interface StationParcelReads {
    interface Access {
        /** Workflow must verify issued Operations authority on this actual ConnectionHolder. */
        void requireCurrent(Object physicalTransactionResource);
        /** Dispatch must verify this exact parcel/shipment is currently held at the admitted site. */
        void requireHeld(Binding binding);
    }
    record Binding(UUID parcelId, UUID shipmentId) {}
    record Parcel(UUID parcelId, UUID shipmentId, String barcode, String parcelState,
                  String handlingState, long handlingVersion) {}
    /** At most100 distinct Dispatch-held bindings; preserve input order or fail the whole read. */
    List<Parcel> get(Access access, List<Binding> bindings);
    /** Canonical exact barcode only; a located reference is rechecked by Dispatch before return. */
    Optional<Binding> resolve(Access access, String barcode);
}
