package com.elogistic.backend.orders.api;

/** Booked routing facts for one already-held parcel; not a current route/Sorting decision. */
public interface StationParcelRoutingReads {
    record Routing(java.util.UUID parcelId, java.util.UUID shipmentId, String serviceCode,
                   String datasetVersion, String originCode, String destinationCode,
                   String classification, String dropOffCode, long handlingVersion) {}
    /** Reuses Inventory access without extending its six-field DTO or disclosure scope. */
    Routing get(StationParcelReads.Access access, StationParcelReads.Binding binding);
}
