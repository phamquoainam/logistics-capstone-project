package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Outstanding;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import java.time.Instant;
import java.util.*;

/**
 * Prepares the immutable line set under the owning shift lock. Inputs must come
 * from the complete current journal, never a paginated client view. No posting,
 * reassignment or assertion that cash was received merely because the shift ended.
 */
public final class CashierShiftSummary {
    private CashierShiftSummary() {}

    public sealed interface Evidence permits Pending, Counted {}

    /** Physical possession when confirmation is absent. UNKNOWN also covers an uncertain outcome. */
    public enum Holder { COURIER, CASHIER, UNKNOWN }

    public record Pending(Holder holder) implements Evidence {
        public Pending { Objects.requireNonNull(holder); }
    }

    /** An independently authenticated statement from the current journal, never a client-supplied actor. */
    public record HolderStatement(Scope scope, UUID collectionId, UUID actorId, Holder holder) {
        public HolderStatement {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(collectionId);
            Objects.requireNonNull(actorId);
            Objects.requireNonNull(holder);
        }
        private boolean matches(Outstanding row, UUID actor) {
            return scope.equals(row.scope()) && collectionId.equals(row.receipt().collectionId())
                    && actorId.equals(actor);
        }
        @Override public String toString() { return "HolderStatement[redacted]"; }
    }

    /** Compare only after checking the locked line is still pending and both sources are current. */
    public static Item pendingItem(CashierShift shift, Instant now, Outstanding row,
                                   HolderStatement courier, HolderStatement cashier) {
        if (shift == null || row == null || courier == null || cashier == null
                || !courier.matches(row, row.scope().courierId()) || !cashier.matches(row, shift.cashierId()))
            throw invalid();
        shift.requireCount(row.scope(), cashier.actorId(), now);
        var holder = courier.holder() == cashier.holder() ? courier.holder() : Holder.UNKNOWN;
        return new Item(row.scope(), row.receipt().collectionId(), new Pending(holder));
    }

    /** Already posted values from an original count receipt. Never infer acceptance from the count. */
    public record Counted(Reference receipt, UUID cashierId, long countedVnd, long acceptedVnd,
                          Optional<Reference> discrepancy) implements Evidence {
        public Counted {
            Objects.requireNonNull(receipt);
            Objects.requireNonNull(cashierId);
            Objects.requireNonNull(discrepancy);
            if (acceptedVnd < 0 || acceptedVnd > countedVnd) throw invalid();
        }
        @Override public String toString() { return "Counted[redacted]"; }
    }

    public record Item(Scope scope, UUID collectionId, Evidence evidence) {
        public Item {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(collectionId);
            Objects.requireNonNull(evidence);
        }
        @Override public String toString() { return "ShiftItem[redacted]"; }
    }

    public record Line(Item item, long dueVnd, long declaredVnd) {
        public boolean needsReview() {
            return !(item.evidence() instanceof Counted count) || count.discrepancy().isPresent();
        }
        @Override public String toString() { return "ShiftLine[redacted]"; }
    }

    public static final class Summary {
        private final CashierShift shift;
        private final List<Line> lines;
        private final long due, declared, counted, accepted;

        private Summary(CashierShift shift, List<Line> lines) {
            this.shift = shift;
            this.lines = List.copyOf(lines);
            due = lines.stream().mapToLong(Line::dueVnd).reduce(0, Math::addExact);
            declared = lines.stream().mapToLong(Line::declaredVnd).reduce(0, Math::addExact);
            var confirmed = lines.stream().map(l -> l.item().evidence())
                    .filter(Counted.class::isInstance).map(Counted.class::cast).toList();
            counted = confirmed.stream().mapToLong(Counted::countedVnd).reduce(0, Math::addExact);
            accepted = confirmed.stream().mapToLong(Counted::acceptedVnd).reduce(0, Math::addExact);
        }
        public CashierShift shift() { return shift; }
        public List<Line> lines() { return lines; }
        public long dueVnd() { return due; }
        public long declaredVnd() { return declared; }
        public long confirmedCountedVnd() { return counted; }
        public long acceptedVnd() { return accepted; }
        public long outstandingVnd() { return due - accepted; }
        public long unallocatedVnd() { return counted - accepted; }
    }

    /** Credits in the original request snapshot precede this shift's own count. */
    public static Summary prepare(CashierShift shift, List<Outstanding> original, List<Item> journal) {
        if (shift == null || !shift.open() || original == null || journal == null
                || original.size() != journal.size()) throw invalid();
        var byCollection = new HashMap<UUID, Item>();
        var requests = new HashMap<UUID, Scope>();
        var receipts = new HashMap<UUID, Scope>();
        var countsByRequest = new HashMap<UUID, Optional<Reference>>();
        var discrepancies = new HashSet<UUID>();
        var shipments = new HashSet<UUID>();
        var obligations = new HashSet<UUID>();
        for (var entry : journal) {
            if (entry == null || byCollection.put(entry.collectionId(), entry) != null) throw invalid();
            var scope = entry.scope();
            if (!scope.stationId().equals(shift.stationId()) || !scope.assignment().equals(shift.assignment())
                    || !scope.shift().equals(shift.shift()) || scope.courierId().equals(shift.cashierId()))
                throw invalid();
            var previous = requests.put(scope.request().id(), scope);
            if (previous != null && !scope.equals(previous)) throw invalid();
            // V96 confirms the entire request atomically. Pending items can have different holders,
            // but no single request can be both pending and counted, or have multiple receipts.
            var evidence = entry.evidence() instanceof Counted count
                    ? Optional.of(count.receipt()) : Optional.<Reference>empty();
            var originalCount = countsByRequest.putIfAbsent(scope.request().id(), evidence);
            if (originalCount != null && !originalCount.equals(evidence)) throw invalid();
        }
        var lines = new ArrayList<Line>();
        for (var row : original) {
            if (row == null) throw invalid();
            var receipt = row.receipt();
            var terms = receipt.original().terms();
            var entry = byCollection.remove(receipt.collectionId());
            if (entry == null || !entry.scope().equals(row.scope())
                    || !shipments.add(terms.shipmentId()) || !obligations.add(terms.obligation().id())) throw invalid();
            long due = CodCollectionCheck.remainingVnd(receipt, row.creditedVnd());
            if (entry.evidence() instanceof Counted count) {
                var previous = receipts.put(count.receipt().id(), entry.scope());
                if (previous != null && !previous.equals(entry.scope())) throw invalid();
                if (count.discrepancy().isPresent() && !discrepancies.add(count.discrepancy().get().id()))
                    throw invalid();
                if (!count.cashierId().equals(shift.cashierId()) || count.acceptedVnd() > due) throw invalid();
                if ((count.countedVnd() != due || count.acceptedVnd() != due
                        || count.countedVnd() != row.declaredVnd()) && count.discrepancy().isEmpty()) throw invalid();
            }
            lines.add(new Line(entry, due, row.declaredVnd()));
        }
        lines.sort(Comparator.comparing(line -> line.item().collectionId()));
        return new Summary(shift, lines);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("COD_SHIFT_JOURNAL_INVALID");
    }
}
