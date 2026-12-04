package com.elogistic.backend.merchant.api;

import java.time.Instant;
import java.util.UUID;

/** Minimal current coverage for the issued OPS transaction; not a routing decision or authority. */
public interface OperationsCoverageReads {
    @FunctionalInterface
    interface Access {
        /** Delegate to the live Dispatch Inventory View, retaining its Identity/Network locks. */
        void requireCurrent(Object physicalTransactionResource);
    }

    NetworkCoverageReads.Availability availability(Access access, String fromAreaCode,
                                                  String toAreaCode, String serviceCode);

    /** Source-bound half-open window; no View/authority escapes with these immutable facts.
     * A mutation must recheck these bounds against database time at native deferred completion. */
    record Validity(UUID coverageId, long publishedVersion, Instant effectiveFrom, Instant effectiveTo) {}
    record Resolution(NetworkCoverageReads.Availability availability, Validity validity) {}

    /** Legacy availability alone is insufficient for a time-sensitive mutation.
     * Old implementations fail closed rather than invent an unbounded validity window. */
    default Resolution resolve(Access access, String fromAreaCode, String toAreaCode, String serviceCode) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }
}
