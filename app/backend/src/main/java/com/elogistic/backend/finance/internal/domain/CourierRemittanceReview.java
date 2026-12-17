package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.time.Instant;
import java.util.*;

/**
 * Finance preview for an exact selection, never an authorization, receipt or allocation.
 * The owner checks access and excludes unresolved prior submissions under lock before
 * providing eligible collections. Absent history must not be mapped to zero credit.
 */
public final class CourierRemittanceReview {
    private CourierRemittanceReview() {}

    public record Balance(Recorded collection, long creditedVnd) {
        public Balance { Objects.requireNonNull(collection); }
        @Override public String toString() { return "RemittanceBalance[redacted]"; }
    }

    /** assignmentVersion refers to the original delivery, independently of the cash desk. */
    public record Due(UUID collectionId, long assignmentVersion, long dueVnd) {
        @Override public String toString() { return "RemittanceDue[redacted]"; }
    }

    public record Selection(UUID courierId, UUID stationId, UUID shiftId, long shiftVersion,
                            UUID shiftAssignmentId, long shiftAssignmentVersion, List<Due> items) {
        public Selection { items = items.stream().sorted(Comparator.comparing(Due::collectionId)).toList(); }
        @Override public String toString() { return "RemittanceSelection[redacted]"; }
    }

    public record Declaration(UUID collectionId, long declaredVnd) {
        public Declaration {
            if (collectionId == null || collectionId.equals(new UUID(0, 0)) || declaredVnd < 0) throw invalid();
        }
        @Override public String toString() { return "RemittanceDeclaration[redacted]"; }
    }

    public record Line(Due original, long declaredVnd) {
        public boolean differs() { return original.dueVnd() != declaredVnd; }
        @Override public String toString() { return "RemittanceLine[redacted]"; }
    }

    /** Consumes the complete locked selection only, never a page or a body-supplied balance. */
    public static Selection select(CashierShift current, UUID courierId, Instant now, List<Balance> eligible) {
        if (current == null || eligible == null || eligible.isEmpty()) throw invalid();
        current.requireSubmission(current.shift(), current.assignment(), current.stationId(), courierId, now);
        for (var row : eligible) {
            if (row == null || row.collection().collectedAt().isAfter(now)) throw invalid();
        }
        return selection(courierId, current.stationId(), current.shift(), current.assignment(), eligible);
    }

    private static Selection selection(UUID courierId, UUID station, Reference shift,
                                       Reference assignment, List<Balance> eligible) {
        var shipments = new HashSet<UUID>();
        var obligations = new HashSet<UUID>();
        var items = new HashMap<UUID, Due>();
        for (var balance : eligible) {
            var receipt = balance.collection();
            var original = receipt.original();
            if (!courierId.equals(original.delivery().courierId())
                    || !shipments.add(original.terms().shipmentId())
                    || !obligations.add(original.terms().obligation().id())) throw invalid();
            var due = new Due(receipt.collectionId(), original.delivery().assignment().version(),
                    CodCollectionCheck.remainingVnd(receipt, balance.creditedVnd()));
            if (items.put(receipt.collectionId(), due) != null) throw invalid();
        }
        return new Selection(courierId, station, shift.id(), shift.version(),
                assignment.id(), assignment.version(), List.copyOf(items.values()));
    }

    /** Reload authoritative inputs before submission and repeat under the same locks before commit. */
    public static List<Line> recheck(Selection reviewed, CashierShift current, UUID courierId,
                                     Instant now, List<Balance> eligible, List<Declaration> submitted) {
        var fresh = select(current, courierId, now, eligible);
        if (!fresh.equals(reviewed)) throw invalid();
        return bind(fresh, submitted);
    }

    /**
     * Matches a previously authorized read of the immutable original request. The
     * owning store must first scope the lookup by environment, operation, actor
     * and key. A missing or uncertain result is never permission to resubmit.
     * Historical lookup remains separate from select(), which requires an open shift.
     */
    public static Reference matchOriginal(UUID currentCourier, UUID authorizedStation,
                                          UUID originalKey, UUID lookupKey, Selection reviewed,
                                          List<Declaration> submitted,
                                          List<CashierCountReview.Outstanding> original) {
        if (originalKey == null || originalKey.equals(new UUID(0, 0)) || !originalKey.equals(lookupKey)
                || original == null || original.isEmpty() || original.getFirst() == null || reviewed == null)
            throw invalid();
        var scope = original.getFirst().scope();
        if (!scope.courierId().equals(currentCourier) || !scope.stationId().equals(authorizedStation))
            throw invalid();
        var balances = new ArrayList<Balance>();
        var declarations = new ArrayList<Declaration>();
        for (var row : original) {
            if (row == null || !scope.equals(row.scope())) throw invalid();
            balances.add(new Balance(row.receipt(), row.creditedVnd()));
            declarations.add(new Declaration(row.receipt().collectionId(), row.declaredVnd()));
        }
        var prior = selection(scope.courierId(), scope.stationId(), scope.shift(), scope.assignment(), balances);
        requireOriginalLines(reviewed, submitted, prior, declarations);
        return scope.request();
    }

    /** Only compare against the entire original selection read under verified receipt scope. */
    public static void requireOriginalLines(Selection reviewed, List<Declaration> submitted,
                                            Selection prior, List<Declaration> declarations) {
        if (prior == null || prior.items().isEmpty() || !prior.equals(reviewed)
                || !bind(prior, declarations).equals(bind(prior, submitted))) throw invalid();
    }

    private static List<Line> bind(Selection fresh, List<Declaration> submitted) {
        if (submitted == null || submitted.size() != fresh.items().size()) throw invalid();
        var byId = new HashMap<UUID, Long>();
        for (var row : submitted) {
            if (row == null || byId.put(row.collectionId(), row.declaredVnd()) != null) throw invalid();
        }
        var lines = new ArrayList<Line>();
        for (var due : fresh.items()) {
            Long amount = byId.remove(due.collectionId());
            if (amount == null) throw invalid();
            lines.add(new Line(due, amount));
        }
        return List.copyOf(lines);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COD_REMITTANCE_REVIEW_INVALID");
    }
}
