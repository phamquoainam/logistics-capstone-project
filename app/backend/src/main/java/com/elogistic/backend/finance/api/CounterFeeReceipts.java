package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Original committed walk-in freight receipt only. No collection, COD, credit or settlement action. */
public interface CounterFeeReceipts {
    record CommittedCash(UUID receiptId, UUID originalKey, UUID transaction, long version, UUID station,
                         Optional<UUID> partnerPoint, UUID quote, UUID shipment, long receivedVnd, Instant committedAt) {
        @Override public String toString() { return "CounterCashReceipt[redacted]"; }
    }

    interface Access {
        void requireReceipt(Object resource, UUID transaction, long version, UUID originalKey);
    }

    /**
     * Authorize before lookup. Only a committed simulated-cash receipt in VND may be projected.
     * Retain locks and private guards through commit. A missing or uncertain result cannot permit a new charge.
     */
    CommittedCash byOriginalKey(Access access, UUID transaction, long version, UUID originalKey);
}
