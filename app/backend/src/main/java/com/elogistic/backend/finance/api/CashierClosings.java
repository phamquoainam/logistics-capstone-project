package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CashierRemittanceReads.Desk;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Totals;
import java.util.UUID;

/** An authenticated Finance session supplies the actor. No client totals or holder assertions. */
public interface CashierClosings {
    record Review(Desk desk, Totals totals, String fingerprint) {
        @Override public String toString() { return "ClosingReview[redacted]"; }
    }

    Review review(RemittanceAccess access, UUID cashier, Desk desk);
    Desk confirm(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint);
    Desk receipt(RemittanceAccess access, UUID cashier, Desk desk, UUID key, String fingerprint);
}
