package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.UUID;

/** R19. An Operations issuer binds both people and the Station to this transaction.
 * The receipt describes one historical assignment. It grants no right to open or count. */
public interface CashierAssignments {
    sealed interface Command permits Assign, Replace {}
    record Assign(Instant start, Instant end) implements Command {}
    record Replace(Reference shift, Reference assignment, String reason) implements Command {
        @Override public String toString() { return "ReplaceCashier[redacted]"; }
    }
    record Receipt(Reference shift, Reference assignment, Instant recordedAt) {
        @Override public String toString() { return "AssignmentReceipt[redacted]"; }
    }

    Receipt confirm(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier, UUID key, Command command);
    Receipt receipt(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier, UUID key, Command command);
}
