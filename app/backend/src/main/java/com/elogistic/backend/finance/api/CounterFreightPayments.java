package com.elogistic.backend.finance.api;

import java.util.UUID;

/** J3 simulated cash at a Station. Binding is assembled by the owning workflow, never from a browser body. */
public interface CounterFreightPayments {
    record Command(UUID obligation, UUID originalKey, long receivedVnd) {
        public Command {
            requireId(obligation);
            requireId(originalKey);
            if (receivedVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "CounterCashCommand[redacted]"; }
    }

    /** Current session and locked counter transaction, confirmed Booking and consumed Quote. */
    record Binding(UUID actor, UUID transaction, long version, UUID station, UUID quote, UUID shipment,
                   long amountVnd) {
        public Binding {
            requireId(actor);
            requireId(transaction);
            requireId(station);
            requireId(quote);
            requireId(shipment);
            if (version < 1 || amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "CounterCashBinding[redacted]"; }
    }

    /** Require FREIGHT_PAYMENT_RECORD at this Station. Retain private checks to commit. */
    interface Access {
        Binding requireCurrent(Object resource, Command command);
    }

    /**
     * Require current admission and match the Finance obligation in the original transaction.
     * Return to the HTTP caller only after commit. On uncertainty look up the original receipt first.
     * Same key with different content conflicts. No second charge across transaction revisions.
     */
    CounterFeeReceipts.CommittedCash record(Access access, Command command);

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COUNTER_CASH_INVALID");
    }
}
