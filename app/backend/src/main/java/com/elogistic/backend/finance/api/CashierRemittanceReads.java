package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Internal read model for one authorized desk. Never a close summary or a write permit. */
public interface CashierRemittanceReads {
    enum Filter { ALL, PENDING, MATCHED, DISCREPANCY }

    record Desk(UUID stationId, Reference shift, Reference assignment, Instant start, Instant end) {
        @Override public String toString() { return "CashierDesk[redacted]"; }
    }

    /** No count receipt means no observed amount. Shortage and excess are never offset. */
    record Count(UUID receiptId, Instant recordedAt, long countedVnd, long acceptedVnd,
                 long outstandingVnd, long excessVnd, int discrepancies) {
        @Override public String toString() { return "CashierCount[redacted]"; }
    }

    record Request(UUID requestId, Instant recordedAt, UUID courierId, int collections,
                   long dueVnd, long declaredVnd, Optional<Count> count) {
        @Override public String toString() { return "CashierRequest[redacted]"; }
    }

    /** Across all requests on the desk, independent of filters. Pending cash is not a counted shortage. */
    record Totals(int collections, int pending, int discrepancies, long dueVnd, long declaredVnd,
                  long pendingVnd, long countedVnd, long acceptedVnd, long shortageVnd, long excessVnd) {
        @Override public String toString() { return "CashierTotals[redacted]"; }
    }

    record Page(Desk desk, Totals totals, List<Request> requests, Optional<UUID> nextAfter) {
        public Page { requests = List.copyOf(requests); }
        @Override public String toString() { return "CashierPage[redacted]"; }
    }

    /** Only the assigned desk awaiting opening during its effective interval. No journal or write authority. */
    Desk assigned(RemittanceAccess access, UUID cashier, UUID station);

    /** Resolve from the authorized actor and Station. A missing or ambiguous open shift is unavailable. */
    Desk current(RemittanceAccess access, UUID cashier, UUID station);

    /** Resolve an already committed closure from the exact pre-close desk and original cashier key.
     * Returns the historical desk only. Missing evidence never permits repeating the close. */
    Desk recoverClosing(RemittanceAccess access, UUID cashier, Desk before, UUID originalKey);

    /** Exact closing revision from the receipt. A current desk is never a fallback. */
    Page history(RemittanceAccess access, UUID cashier, Desk closed, Optional<UUID> courier,
                 Filter filter, Optional<UUID> after, int limit);

    /** Start with an empty cursor. A changed shift, assignment or invalid cursor requires a fresh read. */
    Page list(RemittanceAccess access, UUID cashier, Desk desk, Optional<UUID> courier,
              Filter filter, Optional<UUID> after, int limit);
}
