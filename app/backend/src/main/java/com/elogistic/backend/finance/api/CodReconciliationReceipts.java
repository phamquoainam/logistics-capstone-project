package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Recover the definitive result of an existing reconciliation command. Never initiates a close. */
public interface CodReconciliationReceipts {
    record Original(UUID organization, LocalDate day, UUID key, String digest) {
        public Original {
            if (organization == null || organization.equals(new UUID(0, 0)) || day == null
                    || key == null || key.equals(new UUID(0, 0)) || digest == null || !digest.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("INVALID_RECONCILIATION_RECEIPT_REQUEST");
        }
        @Override public String toString() { return "Original[redacted]"; }
    }

    record Receipt(UUID period, LocalDate day, Instant closedAt, int lines, long matchedVnd) {
        public Receipt {
            if (period == null || period.equals(new UUID(0,0)) || day == null || closedAt == null
                    || lines < 1 || matchedVnd < 0) throw new Unavailable();
        }
        @Override public String toString() { return "Receipt[redacted]"; }
    }

    final class Unavailable extends IllegalStateException {
        public Unavailable() { super("RECONCILIATION_RECEIPT_UNAVAILABLE"); }
    }

    final class Conflict extends IllegalStateException {
        public Conflict() { super("RECONCILIATION_ORIGINAL_CONFLICT"); }
    }

    Receipt lookup(CodReconciliationAccess access, Original command);
}
