package com.elogistic.backend.orders.api;

/** Immutable booked routing under distinct Inventory/Trip proofs; never an effective route decision. */
public interface StationParcelRoutingReads {
    record Routing(java.util.UUID parcelId, java.util.UUID shipmentId, String serviceCode,
                   String datasetVersion, String originCode, String destinationCode,
                   String classification, String dropOffCode, long handlingVersion) {}
    /** Immutable booked values only: no current handling/custody or booked Final Station claim. */
    record BookedRouting(java.util.UUID parcelId, java.util.UUID shipmentId, String serviceCode,
                         String datasetVersion, String originCode, String destinationCode,
                         String classification, String dropOffCode) {}
    /**
     * Distinct current Dispatch-issued reroute proof. Bind the genuine current OPS
     * TRANSFER_REROUTE/exact-Site finite admission, Trip/assignment/Seal/exact set
     * and actual causal holder in ASSIGNED/HANDOVER_CONFIRMED/IN_TRANSIT before
     * any ARRIVE/Receiving. Inventory holding and expected-transfer label access
     * do not issue this capability. Client IDs/no-op callbacks are never proof.
     * Private owning checks/locks must survive callback expiry through commit.
     */
    interface TripAccess {
        void requireCurrent(Object physicalTransactionResource);
        void requireTripBinding(StationParcelReads.Binding binding);
    }
    /**
     * At most100 distinct exact bindings per batch, in input order or whole-read
     * denial. This transport batch size does not replace the effective reroute
     * policy's Parcel limit. A batch does not attest the complete Seal load; the
     * owning workflow must assemble and verify its complete set before deciding.
     * Same active physical READ_COMMITTED transaction,
     * thread and connection, current proof before/after each owning source read.
     * Reuses immutable Orders/Pricing facts only. No current Site holding,
     * financial/contact payload, physical mutation, new HTTP/ACL or issuer.
     * A legacy provider stays closed until its owning adapter is supplied.
     */
    default java.util.List<BookedRouting> bookedForTrip(TripAccess access,
            java.util.List<StationParcelReads.Binding> bindings) {
        throw new IllegalStateException("STATION_PARCEL_ROUTING_UNAVAILABLE");
    }
    /** Reuses Inventory access without extending its six-field DTO or disclosure scope. */
    Routing get(StationParcelReads.Access access, StationParcelReads.Binding binding);
}
