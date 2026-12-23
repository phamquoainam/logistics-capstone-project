package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CashierRemittanceReads.Desk;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Totals;
import java.util.UUID;

/** An authenticated Finance session supplies the actor. No client totals or holder assertions. */
public interface CashierClosings {
    record Waiting(UUID collectionId, RemittanceHolders.Holder holder, long dueVnd) {
        @Override public String toString() { return "PendingLine[redacted]"; }
    }

    record Review(Desk desk, Totals totals, String fingerprint, java.util.List<Waiting> pending) {
        public Review { pending = java.util.List.copyOf(pending); }
        public Review(Desk desk, Totals totals, String fingerprint) {
            this(desk, totals, fingerprint, java.util.List.of());
        }
        @Override public String toString() { return "ClosingReview[redacted]"; }
    }

    Review review(RemittanceAccess access, UUID cashier, Desk desk);
    Desk confirm(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint);
    Desk receipt(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint);
}
