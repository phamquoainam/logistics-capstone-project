package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import java.util.*;

/**
 * Pure review of an already authorized, locked remittance. No posting or receipt.
 * The owner resolves the cash desk separately from the delivery assignment site.
 * Only the physical count per collection comes from the Cashier.
 */
public final class CashierCountReview {
    private CashierCountReview() {}

    public record Scope(Reference request, Reference shift, Reference assignment, UUID stationId, UUID courierId) {
        public Scope {
            Objects.requireNonNull(request);
            Objects.requireNonNull(shift);
            Objects.requireNonNull(assignment);
            requireId(stationId);
            requireId(courierId);
        }
        @Override public String toString() { return "RemittanceScope[redacted]"; }
    }

    /** Finance loads the complete original item set with cumulative credits under lock. */
    public record Outstanding(Scope scope, Recorded receipt, long creditedVnd, long declaredVnd) {
        public Outstanding {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(receipt);
            if (declaredVnd < 0 || !scope.courierId().equals(receipt.original().delivery().courierId())) throw invalid();
        }
        @Override public String toString() { return "Outstanding[redacted]"; }
    }

    public record NoteCount(long denominationVnd, long quantity) {
        public NoteCount {
            if (denominationVnd <= 0 || quantity <= 0) throw invalid();
        }
        @Override public String toString() { return "NoteCount[redacted]"; }
    }

    /** Explicit count, including an explicit zero when no notes were received. */
    public record Observed(UUID collectionId, long countedVnd, List<NoteCount> notes) {
        public Observed {
            requireId(collectionId);
            if (countedVnd < 0 || notes == null) throw invalid();
            var ordered = new TreeMap<Long, NoteCount>();
            long total = 0;
            for (var row : notes) {
                if (row == null || ordered.put(row.denominationVnd(), row) != null) throw invalid();
                total = Math.addExact(total, Math.multiplyExact(row.denominationVnd(), row.quantity()));
            }
            if (total != countedVnd) throw invalid();
            notes = List.copyOf(ordered.values());
        }
        @Override public String toString() { return "Observed[redacted]"; }
    }

    public record Line(UUID collectionId, long declaredVnd, List<NoteCount> notes, CodCollectionCheck.Count comparison) {
        public Line { notes = List.copyOf(notes); }
        public boolean declarationMismatch() { return declaredVnd != comparison.countedVnd(); }
        public long allocatableVnd() { return Math.min(comparison.dueVnd(), comparison.countedVnd()); }
        @Override public String toString() { return "CountLine[redacted]"; }
    }

    public static final class Review {
        private final Scope scope;
        private final UUID cashierId;
        private final List<Line> lines;
        private final long due, declared, counted, allocatable;

        private Review(Scope scope, UUID cashierId, List<Line> lines) {
            this.scope = scope;
            this.cashierId = cashierId;
            this.lines = List.copyOf(lines);
            declared = lines.stream().mapToLong(Line::declaredVnd).reduce(0, Math::addExact);
            due = lines.stream().mapToLong(l -> l.comparison().dueVnd()).reduce(0, Math::addExact);
            counted = lines.stream().mapToLong(l -> l.comparison().countedVnd()).reduce(0, Math::addExact);
            allocatable = lines.stream().mapToLong(Line::allocatableVnd).reduce(0, Math::addExact);
        }
        public Scope scope() { return scope; }
        public UUID cashierId() { return cashierId; }
        public List<Line> lines() { return lines; }
        public long dueVnd() { return due; }
        public long declaredVnd() { return declared; }
        public long countedVnd() { return counted; }
        public long allocatableVnd() { return allocatable; }
        public long outstandingVnd() { return due - allocatable; }
        public long unallocatedVnd() { return counted - allocatable; }
        public boolean discrepancy() { return outstandingVnd() != 0 || unallocatedVnd() != 0 || lines.stream().anyMatch(Line::declarationMismatch); }
    }

    /** Never use equal batch totals as a substitute for matching each receipt. */
    public static Review compare(CashierShift shift, java.time.Instant now, Scope current,
                                 UUID cashierId, List<Outstanding> expected, List<Observed> counts,
                                 Set<Long> currentDenominations) {
        Objects.requireNonNull(shift).requireCount(current, cashierId, now);
        requireId(cashierId);
        if (cashierId.equals(current.courierId()) || expected == null || counts == null
                || expected.isEmpty() || expected.size() != counts.size()) throw invalid();
        // Supplied by the server under current policy. Never derive the allowlist from submitted notes.
        if (currentDenominations == null || currentDenominations.isEmpty()
                || currentDenominations.stream().anyMatch(d -> d == null || d <= 0)) throw invalid();
        var byId = new HashMap<UUID, Observed>();
        for (var item : counts) {
            if (item == null || item.notes().stream().anyMatch(note -> !currentDenominations.contains(note.denominationVnd()))
                    || byId.putIfAbsent(item.collectionId(), item) != null) throw invalid();
        }
        var obligations = new HashSet<UUID>();
        var shipments = new HashSet<UUID>();
        var lines = new ArrayList<Line>();
        for (var item : expected) {
            if (item == null || !current.equals(item.scope())) throw invalid();
            var receipt = item.receipt();
            var terms = receipt.original().terms();
            var counted = byId.remove(receipt.collectionId());
            if (counted == null || !obligations.add(terms.obligation().id()) || !shipments.add(terms.shipmentId()))
                throw invalid();
            lines.add(new Line(receipt.collectionId(), item.declaredVnd(), counted.notes(), CodCollectionCheck.compareCount(
                    receipt, receipt.collectionId(), cashierId, item.creditedVnd(), counted.countedVnd())));
        }
        if (!byId.isEmpty()) throw invalid();
        lines.sort(Comparator.comparing(Line::collectionId));
        return new Review(current, cashierId, lines);
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw invalid();
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COD_COUNT_BINDING_INVALID");
    }
}
