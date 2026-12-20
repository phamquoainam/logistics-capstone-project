package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodCaseAccess.Action;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import java.time.Instant;
import java.util.UUID;

/** Independent R24 review of two committed correction receipts. No matching or payment. */
public interface CodDiscrepancyResolutions {
    record Command(Binding binding, UUID correctingReceiptId) {
        public Command {
            if (binding==null || binding.action()!=Action.COD_DISCREPANCY_RESOLVE || binding.revision()!=1
                    || correctingReceiptId==null || correctingReceiptId.equals(new UUID(0,0)))
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "ResolutionCommand[redacted]"; }
    }
    record Receipt(UUID caseId, long revision, UUID receiptId, Instant recordedAt) {
        public Receipt {
            if (caseId==null || caseId.equals(new UUID(0,0)) || revision!=2 || receiptId==null
                    || receiptId.equals(new UUID(0,0)) || recordedAt==null)
                throw new CodReconciliationReceipts.Unavailable();
        }
        @Override public String toString() { return "ResolutionReceipt[redacted]"; }
    }

    Receipt resolve(CodCaseAccess access, Command command);
    Receipt receipt(CodCaseAccess access, Command command);
}
