package com.elogistic.backend.finance.api;

import java.util.UUID;
import java.util.Optional;

/** Approve the whole verified outstanding freight; never an amount from HTTP.
 * The existing Finance source verifies the period, independent reviews and receipts. */
public interface FreightDeductionApprovals {
    final class Conflict extends IllegalStateException {
        public Conflict(){super("FREIGHT_KEY_CONFLICT");}
    }
    record Review(UUID id,long revision) {
        public Review {
            if(id==null || id.equals(new UUID(0,0)) || revision<1)
                throw new CodReconciliationReceipts.Unavailable();
        }
    }
    record Receipt(UUID id,long revision,long approvedVnd) {
        public Receipt {
            if(id==null || id.equals(new UUID(0,0)) || revision<1 || approvedVnd<1)
                throw new CodReconciliationReceipts.Unavailable();
        }
    }
    Receipt approve(FreightAdjustmentAccess access,FreightAdjustmentAccess.Binding binding,Review review);
    Optional<Receipt> receipt(FreightAdjustmentAccess access,FreightAdjustmentAccess.Binding binding,Review review);
}
