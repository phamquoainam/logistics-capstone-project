package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.ReceiptLine;
import java.util.List;
import java.util.UUID;

/** Issued Station and Workforce proofs stay in the original transaction. Never serialize the command key. */
public interface CashierCounts {
    record Form(UUID requestId, UUID courierId, String policyVersion, Original original) {
        @Override public String toString() { return "CountForm[redacted]"; }
    }

    record Note(long denominationVnd, long quantity) {}
    record Observation(UUID collectionId, boolean zeroConfirmed, List<Note> notes) {
        public Observation { notes = List.copyOf(notes); }
        @Override public String toString() { return "CashObservation[redacted]"; }
    }
    record Command(Form form, List<Observation> observations) {
        public Command { observations = List.copyOf(observations); }
        @Override public String toString() { return "CountCommand[redacted]"; }
    }

    /** All allocations belong to one receipt. No raw notes, key, employee profile or POD. */
    record Receipt(UUID requestId, List<ReceiptLine> lines) {
        public Receipt { lines = List.copyOf(lines); }
        @Override public String toString() { return "CountReceipt[redacted]"; }
    }

    Form preview(RemittanceAccess access, CashierShiftAccess staff, UUID cashier, UUID station, UUID request,
                 Reference shift, Reference assignment);
    Receipt confirm(RemittanceAccess access, CashierShiftAccess staff, UUID cashier, UUID station,
                    UUID key, Command command);
    Receipt receipt(RemittanceAccess access, UUID cashier, UUID station, UUID key, Command original);
}
