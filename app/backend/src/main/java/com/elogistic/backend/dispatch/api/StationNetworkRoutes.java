package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.UUID;

/** Minimal current Network facts for an already-held Station parcel, never a sort decision. */
public interface StationNetworkRoutes {
    /** Workflow must bridge the genuine synchronous Inventory view, which holds the Network lock. */
    interface Access {
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId, UUID shipmentId, UUID originSiteId);
    }
    /** Combine immutable Orders destination/service with the current Merchant coverage reference.
     * This is an internal owner-port input, not a client-supplied claim of coverage availability. */
    record Candidate(UUID parcelId, UUID shipmentId, UUID originSiteId, UUID destinationSiteId,
                     UUID linkId, long linkVersion, String datasetVersion, String serviceCode,
                     String originAreaCode, String destinationAreaCode, String dropOffCode) {}
    record Route(UUID originSiteId, long originSiteVersion, UUID destinationSiteId,
                 String destinationCode, long destinationSiteVersion, UUID linkId, long linkVersion,
                 String datasetVersion, String serviceCode, String originAreaCode,
                 String destinationAreaCode, Instant effectiveFrom, Instant effectiveTo) {}
    /** Revalidate the exact direct link; does not infer a multi-hop route or authorize a mutation. */
    Route validate(Access access, Candidate candidate);
    enum Code { VALIDATION_FAILED, ROUTE_STALE, ROUTE_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(code.name()); this.code=code; }
        public Code code() { return code; }
    }
}
