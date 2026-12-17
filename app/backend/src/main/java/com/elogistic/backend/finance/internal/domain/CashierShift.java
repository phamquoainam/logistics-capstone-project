package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-side snapshot only. The owning transaction supplies current locked facts,
 * checks authorization and repeats the checks before commit. No implicit rollover.
 */
public record CashierShift(Reference shift, Reference assignment, UUID stationId, UUID cashierId,
                           Instant start, Instant end, boolean open) {
    public CashierShift {
        Objects.requireNonNull(shift);
        Objects.requireNonNull(assignment);
        requireId(stationId);
        requireId(cashierId);
        if (start == null || end == null || !start.isBefore(end)) throw invalid();
    }

    /** Compare current revisions under the same assignment locks, never the historical ledger. */
    public void requireNoConflict(Collection<CashierShift> otherCurrentAssignments) {
        Objects.requireNonNull(otherCurrentAssignments);
        for (var other : otherCurrentAssignments) {
            if (other == null) throw invalid();
            if (other.shift.id().equals(shift.id()) || other.assignment.id().equals(assignment.id()))
                throw invalid();
            if (open && other.open && cashierId.equals(other.cashierId)
                    && start.isBefore(other.end) && other.start.isBefore(end)) throw invalid();
        }
    }

    /** The current grant and eligibility of each collection are checked separately. */
    public void requireSubmission(Reference expectedShift, Reference expectedAssignment,
                                  UUID station, UUID submittingCourier, Instant now) {
        requireId(submittingCourier);
        if (!open || !shift.equals(expectedShift) || !assignment.equals(expectedAssignment)
                || !stationId.equals(station) || cashierId.equals(submittingCourier)
                || now == null || now.isBefore(start) || !now.isBefore(end)) throw invalid();
    }

    public void requireCount(CashierCountReview.Scope request, UUID actor, Instant now) {
        Objects.requireNonNull(request);
        requireSubmission(request.shift(), request.assignment(), request.stationId(), request.courierId(), now);
        if (!cashierId.equals(actor)) throw invalid();
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COD_SHIFT_BINDING_INVALID");
    }

    @Override public String toString() { return "CashierShift[redacted]"; }
}
