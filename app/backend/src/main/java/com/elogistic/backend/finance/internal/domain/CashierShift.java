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
                           Instant start, Instant end, State state) {
    public enum State { ASSIGNED, OPEN, CLOSED }

    /** Only VERIFIED_EMPTY allows a change. A completed count still implies activity. */
    public enum Activity { VERIFIED_EMPTY, PRESENT, UNAVAILABLE }

    /** Compatibility with existing snapshots of explicitly opened and closed shifts. */
    public CashierShift(Reference shift, Reference assignment, UUID stationId, UUID cashierId,
                        Instant start, Instant end, boolean open) {
        this(shift, assignment, stationId, cashierId, start, end, open ? State.OPEN : State.CLOSED);
    }

    public boolean open() { return state == State.OPEN; }

    /** Internal policy only. The owner checks current permissions, membership, Station
     * and capability separately. Actor IDs are resolved identities, never role labels. */
    public static CashierShift assign(UUID shiftId, UUID assignmentId, UUID station, UUID manager, UUID cashier,
                                      Instant start, Instant end, Instant now, Collection<CashierShift> others) {
        requireId(manager);
        var planned = new CashierShift(new Reference(shiftId, 1), new Reference(assignmentId, 1),
                station, cashier, start, end, State.ASSIGNED);
        if (manager.equals(cashier) || now == null || !now.isBefore(end)) throw invalid();
        planned.requireNoConflict(others);
        return planned;
    }

    /** A change consumes the current shift revision and never inherits an earlier opening. */
    public CashierShift reassign(Reference expected, UUID station, UUID manager, UUID replacement,
                                 String reason, Instant now, Activity activity, Collection<UUID> priorManagers,
                                 Collection<CashierShift> others) {
        requireId(manager);
        requireId(replacement);
        if (state == State.CLOSED || !shift.equals(expected) || !stationId.equals(station)
                || manager.equals(replacement) || cashierId.equals(replacement)
                || reason == null || reason.isBlank() || now == null || !now.isBefore(end)
                || activity != Activity.VERIFIED_EMPTY) throw invalid();
        requireIndependent(replacement, priorManagers);
        var planned = new CashierShift(next(shift), next(assignment), stationId, replacement,
                start, end, State.ASSIGNED);
        planned.requireNoConflict(others);
        return planned;
    }

    /** The opening is its own transition, not a side effect of assignment or submission. */
    public CashierShift openBy(Reference expected, Reference expectedAssignment, UUID station, UUID actor,
                               Instant now, Collection<UUID> assigningManagers) {
        if (state != State.ASSIGNED || !shift.equals(expected) || !assignment.equals(expectedAssignment)
                || !stationId.equals(station) || !cashierId.equals(actor) || now == null
                || now.isBefore(start) || !now.isBefore(end)) throw invalid();
        requireIndependent(actor, assigningManagers);
        return new CashierShift(next(shift), assignment, stationId, cashierId, start, end, State.OPEN);
    }

    private static Reference next(Reference current) {
        return new Reference(current.id(), Math.incrementExact(current.version()));
    }

    /** The owning query supplies the complete set of assigning identities under lock. */
    private static void requireIndependent(UUID cashier, Collection<UUID> managers) {
        if (managers == null || managers.isEmpty()) throw invalid();
        for (var actor : managers) {
            requireId(actor);
            if (actor.equals(cashier)) throw invalid();
        }
    }

    public CashierShift {
        Objects.requireNonNull(shift);
        Objects.requireNonNull(state);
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
            if (state != State.CLOSED && other.state != State.CLOSED && cashierId.equals(other.cashierId)
                    && start.isBefore(other.end) && other.start.isBefore(end)) throw invalid();
        }
    }

    /** The current grant and eligibility of each collection are checked separately. */
    public void requireSubmission(Reference expectedShift, Reference expectedAssignment,
                                  UUID station, UUID submittingCourier, Instant now) {
        requireId(submittingCourier);
        if (!open() || !shift.equals(expectedShift) || !assignment.equals(expectedAssignment)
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
