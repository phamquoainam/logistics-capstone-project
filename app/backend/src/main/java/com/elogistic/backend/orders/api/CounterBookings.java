package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CounterStationInputs.Fingerprint;
import com.elogistic.backend.orders.api.CounterStationInputs.Selection;
import com.elogistic.backend.pricing.api.CounterQuotes;
import java.time.Instant;
import java.util.UUID;

/** J3 Station. Server admission binds the current OPS session, exact selection and action,
 * locks the revision on the original connection and retains authorization through commit. */
public interface CounterBookings {
    record Command(Selection selection, UUID quote, UUID key) {
        public Command {
            if (selection == null || quote == null || key == null || key.equals(new UUID(0,0))
                    || quote.equals(new UUID(0,0))) throw new IllegalArgumentException("COUNTER_COMMAND_REQUIRED");
        }
        @Override public String toString() { return "CounterCommand[redacted]"; }
    }
    record Receipt(UUID shipment, UUID quote, UUID obligation, long amountVnd, Instant bookedAt) {
        @Override public String toString() { return "CounterReceipt[redacted]"; }
    }
    interface Access {
        Fingerprint lockCurrent(Object physical, Command issued);
    }
    /** Workflow supplies the Finance participant. Replays are lookup-only. */
    interface Freight {
        UUID unpaid(CounterQuotes.Input input, UUID shipment, UUID quote, long totalVnd,
                    Instant bookedAt, UUID requestId, boolean replay, java.util.function.Consumer<Object> check);
    }
    /** Do not publish the receipt outside the workflow until commit succeeds. */
    Receipt book(Access access, Command command, UUID requestId);
    Receipt recover(Access access, Command original);
}
