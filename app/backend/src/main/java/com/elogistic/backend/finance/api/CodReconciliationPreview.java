package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Read-only projection for an open day. A digest identifies reviewed inputs and never authorizes closing. */
public interface CodReconciliationPreview {
    record Summary(UUID organization, LocalDate day, int lineCount, int matchedCount,
                   long matchedVnd, String digest, Instant demoCutoff) {
        public Summary(UUID organization, LocalDate day, int lineCount, int matchedCount, long matchedVnd, String digest) {
            this(organization, day, lineCount, matchedCount, matchedVnd, digest, null);
        }
        public Summary {
            if (organization == null || organization.equals(new UUID(0,0)) || day == null
                    || lineCount < 1 || matchedCount < 0 || matchedCount > lineCount
                    || matchedVnd < matchedCount || (matchedCount == 0 && matchedVnd != 0)
                    || digest == null || !digest.matches("[0-9a-f]{64}"))
                throw new CodReconciliationReceipts.Unavailable();
        }
        @Override public String toString() { return "ReconciliationPreview[redacted]"; }
    }

    Summary preview(CodReconciliationAccess access, UUID organization, LocalDate day);
}
