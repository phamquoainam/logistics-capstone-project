package com.elogistic.backend.merchant.api;

/** Minimal current coverage for the issued OPS transaction; not a routing decision or authority. */
public interface OperationsCoverageReads {
    @FunctionalInterface
    interface Access {
        /** Delegate to the live Dispatch Inventory View, retaining its Identity/Network locks. */
        void requireCurrent(Object physicalTransactionResource);
    }

    NetworkCoverageReads.Availability availability(Access access, String fromAreaCode,
                                                  String toAreaCode, String serviceCode);
}
