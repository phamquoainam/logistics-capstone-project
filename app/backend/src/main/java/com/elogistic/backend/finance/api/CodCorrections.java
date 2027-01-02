package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodCaseAccess.Action;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodCaseAccess.Operation;
import java.time.Instant;
import java.util.UUID;

/** Physical correction of one counted item. Independent resolution by Finance follows both receipts. */
public interface CodCorrections {
    /** A candidate never conveys authority. The issued assignment is bound to the live transaction. */
    interface Duties {
        UUID candidate(UUID station, UUID collection);
        CodCaseAccess.Assignment requireCurrent(Object resource, UUID actor, Binding binding);
    }

    enum Step {
        SUBMIT_SHORTAGE(Action.COD_CORRECTION_COURIER),
        ACCEPT_SHORTAGE(Action.COD_CORRECTION_CASHIER),
        ISSUE_EXCESS(Action.COD_CORRECTION_CASHIER),
        ACK_EXCESS(Action.COD_CORRECTION_COURIER);

        public final Action permission;
        Step(Action permission) { this.permission = permission; }
    }

    record Offer(UUID caseId, long caseRevision, UUID collectionId, long differenceVnd, Step step) {
        public Offer {
            if (invalid(caseId) || caseRevision != 1 || invalid(collectionId) || differenceVnd <= 0 || step == null)
                throw new IllegalArgumentException();
        }
        @Override public String toString() { return "CorrectionOffer[redacted]"; }
    }

    /** Echo the exact reviewed action and amount. Finance derives and compares the offer under lock. */
    record Command(Binding binding, Offer expected) {
        public Command {
            if (binding == null || expected == null || binding.operation() == Operation.PREVIEW
                    || binding.action() != expected.step().permission || !binding.caseId().equals(expected.caseId())
                    || binding.revision() != expected.caseRevision()) throw new IllegalArgumentException();
        }
        @Override public String toString() { return "CorrectionCommand[redacted]"; }
    }

    record Receipt(Offer item, UUID receiptId, Instant recordedAt) {
        public Receipt {
            if (item == null || invalid(receiptId) || recordedAt == null)
                throw new CodReconciliationReceipts.Unavailable();
        }
        @Override public String toString() { return "CorrectionReceipt[redacted]"; }
    }

    private static boolean invalid(UUID id) { return id == null || id.equals(new UUID(0,0)); }

    Offer preview(CodCaseAccess access, Binding binding);
    /** An assigned preview is only a candidate. Finance must link the original count and open case under lock. */
    Offer previewCollection(CodCaseAccess access, Binding assigned, UUID collectionId);
    Receipt confirm(CodCaseAccess access, Command command);
    Receipt receipt(CodCaseAccess access, Command command);
}
