package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.*;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Counted;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Holder;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Item;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Pending;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.HolderStatement;
import java.util.Optional;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Balance;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.select;
import static com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.matchOriginal;
import static com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.recheck;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CashierCountReviewTests {
    private final UUID courier = randomUUID(), cashier = randomUUID(), station = randomUUID();
    private final Reference shift = ref(), request = ref(), assignmentRef = ref();
    private final CashierShift active = new CashierShift(shift, assignmentRef, station, cashier,
            Instant.EPOCH, Instant.EPOCH.plusSeconds(3600), true);
    private final Scope scope = new Scope(request, shift, assignmentRef, station, courier);
    private final Recorded a = receipt(randomUUID(), ref()), b = receipt(randomUUID(), ref());
    private final Outstanding first = new Outstanding(scope, a, 25000, 100000), second = new Outstanding(scope, b, 0, 125000);
    private final Observed x = observed(a.collectionId(), 100000), y = observed(b.collectionId(), 125000);

    @Test void dualStatementsResolveEachPendingCollectionWithoutAcceptingMoney() {
        for (var fromCourier : Holder.values()) {
            for (var fromCashier : Holder.values()) {
                var item = CashierShiftSummary.pendingItem(active, Instant.EPOCH, first,
                        new HolderStatement(scope, a.collectionId(), courier, fromCourier),
                        new HolderStatement(scope, a.collectionId(), cashier, fromCashier));
                assertEquals(new Pending(fromCourier == fromCashier ? fromCourier : Holder.UNKNOWN), item.evidence());
                var summary = CashierShiftSummary.prepare(active, List.of(first), List.of(item));
                assertTrue(summary.lines().getFirst().needsReview());
                assertEquals(100000, summary.outstandingVnd());
                assertEquals(0, summary.acceptedVnd());
                assertEquals(0, summary.confirmedCountedVnd());
            }
        }
    }

    @Test void missingOrSubstitutedStatementsCannotBecomeAnUnknownFinding() {
        var id = a.collectionId();
        var c = new HolderStatement(scope, id, courier, Holder.UNKNOWN);
        var k = new HolderStatement(scope, id, cashier, Holder.UNKNOWN);
        assertFalse(c.toString().contains(courier.toString()));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, c, null));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, null, k));
        reject(() -> CashierShiftSummary.pendingItem(active, active.end(), first, c, k));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, k, c));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, c, c));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, k, k));
        reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, second, c, k));
        for (var different : List.of(new Scope(ref(), shift, assignmentRef, station, courier),
                new Scope(request, shift, ref(), station, courier),
                new Scope(request, shift, assignmentRef, randomUUID(), courier),
                new Scope(request, shift, assignmentRef, station, randomUUID()),
                new Scope(request, new Reference(shift.id(), shift.version() + 1), assignmentRef, station, courier))) {
            reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first, c,
                    new HolderStatement(different, id, cashier, Holder.UNKNOWN)));
            reject(() -> CashierShiftSummary.pendingItem(active, Instant.EPOCH, first,
                    new HolderStatement(different, id, courier, Holder.UNKNOWN), k));
        }
    }

    @Test void reversedCountsStillMatchTheExactOutstandingReceipts() {
        var result = compare(active, Instant.EPOCH, scope, cashier, List.of(first, second), List.of(y, x));
        assertEquals(scope, result.scope());
        assertEquals(cashier, result.cashierId());
        assertEquals(225000, result.dueVnd());
        assertEquals(225000, result.countedVnd());
        assertEquals(225000, result.allocatableVnd());
        assertFalse(result.discrepancy());
        var declared = new Outstanding(scope, a, 25000, 90000);
        var mismatch = compare(active, Instant.EPOCH, scope, cashier, List.of(declared), List.of(x));
        assertEquals(90000, mismatch.declaredVnd());
        assertEquals(100000, mismatch.countedVnd());
        assertTrue(mismatch.discrepancy());
        assertThrows(NullPointerException.class, () -> compare(null, Instant.EPOCH, scope, cashier, List.of(first), List.of(x)));
        reject(() -> compare(active, active.end(), scope, cashier, List.of(first), List.of(x)));
        assertEquals(result.lines(), compare(active, Instant.EPOCH, scope, cashier, List.of(second, first), List.of(x, y)).lines());
        assertThrows(UnsupportedOperationException.class, result.lines()::clear);
        assertFalse(result.lines().toString().contains(a.collectionId().toString()));
        assertFalse(first.toString().contains("25000"));
    }

    @Test void identicalBatchTotalsCannotHideAShortageAndAnExcess() {
        var result = compare(active, Instant.EPOCH, scope, cashier, List.of(first, second), List.of(
                observed(x.collectionId(), 91000), observed(y.collectionId(), 134000)));
        assertEquals(result.dueVnd(), result.countedVnd());
        assertEquals(216000, result.allocatableVnd());
        assertEquals(9000, result.outstandingVnd());
        assertEquals(9000, result.unallocatedVnd());
        assertTrue(result.discrepancy());
        assertEquals(2, result.lines().stream().filter(l -> l.comparison().discrepancy()).count());
    }

    @Test void zeroCountPreservesDebtAndOverflowsCannotProduceAReview() {
        var result = compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(observed(x.collectionId(), 0)));
        assertEquals(0, result.allocatableVnd());
        assertEquals(100000, result.outstandingVnd());
        assertThrows(IllegalArgumentException.class, () -> observed(x.collectionId(), -1));
        assertThrows(ArithmeticException.class, () -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, second),
                List.of(x, observed(y.collectionId(), Long.MAX_VALUE))));
    }

    @Test void rejectsMissingExtraRepeatedOrSubstitutedCountsBeforeAllocation() {
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(), List.of()));
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, second), List.of(x)));
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(x, y)));
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, second), List.of(x, x)));
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, first), List.of(x, y)));
        reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(y)));
    }

    @Test void duplicateObligationOrShipmentUnderAnotherReceiptIsRejected() {
        for (var duplicate : List.of(receipt(a.original().terms().shipmentId(), ref()),
                receipt(randomUUID(), a.original().terms().obligation()))) {
            reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, new Outstanding(scope, duplicate, 0, 125000)),
                    List.of(x, observed(duplicate.collectionId(), 125000))));
        }
    }

    @Test void rejectsSelfCountingAndForeignCourierStationShiftOrRequestVersion() {
        reject(() -> compare(active, Instant.EPOCH, scope, courier, List.of(first), List.of(x)));
        reject(() -> compare(active, Instant.EPOCH, scope, new UUID(0, 0), List.of(first), List.of(x)));
        reject(() -> new Outstanding(new Scope(request, shift, assignmentRef, station, randomUUID()), a, 0, 125000));
        for (var other : List.of(new Scope(request, shift, assignmentRef, randomUUID(), courier),
                new Scope(request, new Reference(shift.id(), 2), assignmentRef, station, courier),
                new Scope(new Reference(request.id(), 2), shift, assignmentRef, station, courier),
                new Scope(ref(), shift, assignmentRef, station, courier))) {
            reject(() -> compare(active, Instant.EPOCH, other, cashier, List.of(first), List.of(x)));
        }
    }

    @Test void alreadyCreditedOrInvalidBalanceRejectsWholeBatch() {
        for (long credited : List.of(-1L, 125000L, 125001L)) {
            reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first, new Outstanding(scope, b, credited, 125000)), List.of(x, y)));
        }
    }

    @Test void closingSeparatesUnconfirmedPossessionFromAcceptedMoney() {
        var paid = new Item(scope, x.collectionId(), new Counted(ref(), cashier, 100000, 100000, Optional.empty()));
        var otherRequest = new Scope(ref(), shift, assignmentRef, station, courier);
        var waiting = new Outstanding(otherRequest, b, 0, 125000);
        for (var holder : Holder.values()) {
            var pending = new Item(otherRequest, y.collectionId(), new Pending(holder));
            var summary = CashierShiftSummary.prepare(active, List.of(first, waiting), List.of(pending, paid));
            assertEquals(225000, summary.dueVnd());
            assertEquals(225000, summary.declaredVnd());
            assertEquals(100000, summary.confirmedCountedVnd());
            assertEquals(100000, summary.acceptedVnd());
            assertEquals(125000, summary.outstandingVnd());
            assertEquals(0, summary.unallocatedVnd());
            assertEquals(List.of(pending), summary.lines().stream()
                    .filter(CashierShiftSummary.Line::needsReview).map(CashierShiftSummary.Line::item).toList());
            assertThrows(UnsupportedOperationException.class, summary.lines()::clear);
        }
    }

    @Test void closeKeepsShortageAndExcessAcrossTwoCouriers() {
        var other = new CashierCountReviewTests();
        var secondScope = new Scope(ref(), shift, assignmentRef, station, other.courier);
        var due = new Outstanding(secondScope, other.b, 0, 125000);
        var shortLine = new Item(scope, x.collectionId(), new Counted(ref(), cashier, 91000, 91000, Optional.of(ref())));
        var over = new Item(secondScope, other.b.collectionId(),
                new Counted(ref(), cashier, 134000, 125000, Optional.of(ref())));
        var result = CashierShiftSummary.prepare(active, List.of(first, due), List.of(shortLine, over));
        assertEquals(225000, result.confirmedCountedVnd());
        assertEquals(216000, result.acceptedVnd());
        assertEquals(9000, result.outstandingVnd());
        assertEquals(9000, result.unallocatedVnd());
        assertTrue(result.lines().stream().allMatch(CashierShiftSummary.Line::needsReview));
        var reused = new Item(secondScope, other.b.collectionId(), shortLine.evidence());
        reject(() -> CashierShiftSummary.prepare(active, List.of(first, due), List.of(shortLine, reused)));
    }

    @Test void closeRequiresExactLockedSetAndOriginalShiftVersion() {
        var row = new Item(scope, x.collectionId(), new Pending(Holder.UNKNOWN));
        var changed = new CashierShift(new Reference(shift.id(), 2), assignmentRef, station, cashier,
                active.start(), active.end(), true);
        var closed = new CashierShift(shift, assignmentRef, station, cashier, active.start(), active.end(), false);
        for (var wrong : List.of(changed, closed))
            reject(() -> CashierShiftSummary.prepare(wrong, List.of(first), List.of(row)));
        reject(() -> CashierShiftSummary.prepare(active, List.of(first, second), List.of(row)));
        reject(() -> CashierShiftSummary.prepare(active, List.of(first, second), List.of(row, row)));
        reject(() -> CashierShiftSummary.prepare(active, List.of(second), List.of(row)));
        var stale = new Scope(new Reference(request.id(), 2), shift, assignmentRef, station, courier);
        var other = new Item(stale, y.collectionId(), new Pending(Holder.CASHIER));
        reject(() -> CashierShiftSummary.prepare(active, List.of(first, new Outstanding(stale, b, 0, 125000)),
                List.of(row, other)));
    }

    @Test void closeRejectsUnexplainedAmountsAndConflictingReceipts() {
        var ref = ref();
        for (var bad : List.of(new Counted(ref, courier, 100000, 100000, Optional.empty()),
                new Counted(ref, cashier, 90000, 90000, Optional.empty()),
                new Counted(ref, cashier, 100000, 0, Optional.empty()),
                new Counted(ref, cashier, 120000, 120000, Optional.of(ref())))) {
            var row = new Item(scope, x.collectionId(), bad);
            reject(() -> CashierShiftSummary.prepare(active, List.of(first), List.of(row)));
        }
        var one = new Item(scope, x.collectionId(), new Counted(ref, cashier, 100000, 100000, Optional.empty()));
        var two = new Item(scope, y.collectionId(),
                new Counted(new Reference(ref.id(), 2), cashier, 125000, 125000, Optional.empty()));
        reject(() -> CashierShiftSummary.prepare(active, List.of(first, second), List.of(one, two)));
        reject(() -> CashierShiftSummary.prepare(active, List.of(new Outstanding(scope, a, 25000, 0)), List.of(one)));
        reject(() -> new Counted(ref, cashier, 1, 2, Optional.of(ref())));
        var both = List.of(first, second);
        var paid = new Item(scope, y.collectionId(), new Counted(ref, cashier, 125000, 125000, Optional.empty()));
        assertEquals(225000, CashierShiftSummary.prepare(active, both, List.of(paid, one)).acceptedVnd());
        var anotherReceipt = new Item(scope, y.collectionId(), new Counted(ref(), cashier, 125000, 125000, Optional.empty()));
        var pending = new Item(scope, y.collectionId(), new Pending(Holder.CASHIER));
        for (var invalid : List.of(anotherReceipt, pending)) {
            reject(() -> CashierShiftSummary.prepare(active, both, List.of(one, invalid)));
            reject(() -> CashierShiftSummary.prepare(active, both, List.of(invalid, one)));
        }
        var discrepancy = ref();
        var shortage = new Item(scope, x.collectionId(), new Counted(ref, cashier, 90000, 90000, Optional.of(discrepancy)));
        var excess = new Item(scope, y.collectionId(), new Counted(ref, cashier, 135000, 125000, Optional.of(discrepancy)));
        reject(() -> CashierShiftSummary.prepare(active, both, List.of(shortage, excess)));
    }

    private static Review compare(CashierShift shift, Instant time, Scope scope, UUID actor,
                                  List<Outstanding> expected, List<Observed> counts) {
        return CashierCountReview.compare(shift, time, scope, actor, expected, counts, CashierDenominations.require("TEST", "SIMULATED_VND_1"));
    }

    private static Observed observed(UUID id, long amount) {
        var notes = new java.util.ArrayList<NoteCount>();
        if (amount % 1000 > 0) notes.add(new NoteCount(1, amount % 1000));
        if (amount >= 1000) notes.add(new NoteCount(1000, amount / 1000));
        return new Observed(id, amount, notes);
    }

    @Test void denominationBreakdownIsCanonicalAndMatchesExplicitConfirmation() {
        var large = new NoteCount(50000, 1);
        var small = new NoteCount(10000, 5);
        var notes = new java.util.ArrayList<>(List.of(large, small));
        var count = new Observed(x.collectionId(), 100000, notes);
        notes.clear();
        var result = CashierCountReview.compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(count),
                CashierDenominations.require("TEST", "SIMULATED_VND_1"));
        assertEquals(List.of(small, large), result.lines().getFirst().notes());
        assertEquals(100000, result.countedVnd());
        assertEquals(count, new Observed(x.collectionId(), 100000, List.of(small, large)));
        assertThrows(UnsupportedOperationException.class, count.notes()::clear);
        assertFalse(count.notes().toString().contains("50000"));
        reject(() -> CashierCountReview.compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(count), null));
    }

    @Test void denominationErrorsCannotBeHiddenByTheSubmittedTotal() {
        var id = x.collectionId();
        reject(() -> new Observed(id, 0, null));
        reject(() -> new Observed(id, 1, List.of()));
        reject(() -> new Observed(id, 100000, List.of(new NoteCount(50000, 1))));
        reject(() -> new Observed(id, 100000, List.of(new NoteCount(50000, 1), new NoteCount(50000, 1))));
        reject(() -> new NoteCount(1000, 0));
        reject(() -> new NoteCount(-1, 1));
        assertThrows(ArithmeticException.class, () -> new Observed(id, 0, List.of(new NoteCount(2, Long.MAX_VALUE))));
        assertThrows(ArithmeticException.class, () -> new Observed(id, 0,
                List.of(new NoteCount(1, Long.MAX_VALUE), new NoteCount(2, 1))));
    }

    @Test void courierSelectionUsesCashDeskAndOriginalDeliveryVersionSeparately() {
        var desk = new CashierShift(shift, new Reference(assignmentRef.id(), 3), randomUUID(), cashier,
                active.start(), active.end(), true);
        var one = new Balance(a, 25000);
        var two = new Balance(b, 0);
        var view = select(desk, courier, Instant.EPOCH, List.of(one, two));
        assertEquals(desk.stationId(), view.stationId());
        assertNotEquals(station, view.stationId());
        assertEquals(3, view.shiftAssignmentVersion());
        assertEquals(225000, view.items().stream().mapToLong(Due::dueVnd).sum());
        assertTrue(view.items().stream().allMatch(row -> row.assignmentVersion() == 1));
        var lines = recheck(view, desk, courier, Instant.EPOCH, List.of(two, one), List.of(
                new Declaration(b.collectionId(), 134000), new Declaration(a.collectionId(), 91000)));
        assertTrue(lines.stream().allMatch(CourierRemittanceReview.Line::differs));
        assertThrows(UnsupportedOperationException.class, lines::clear);
        assertFalse(view.toString().contains(courier.toString()));
    }

    @Test void staleCourierReviewStopsBeforeSubmissionEvenAtTheSameStation() {
        var balance = List.of(new Balance(a, 25000));
        var view = select(active, courier, Instant.EPOCH, balance);
        var entries = List.of(new Declaration(a.collectionId(), 100000));
        for (var changed : List.of(ref(), new Reference(assignmentRef.id(), 2))) {
            var replacement = new CashierShift(shift, changed, station, cashier, active.start(), active.end(), true);
            reject(() -> recheck(view, replacement, courier, Instant.EPOCH, balance, entries));
        }
        reject(() -> recheck(view, active, courier, active.end(), balance, entries));
        reject(() -> recheck(view, active, courier, Instant.EPOCH, List.of(new Balance(a, 26000)), entries));
        reject(() -> recheck(view, active, randomUUID(), Instant.EPOCH, balance, entries));
        reject(() -> recheck(view, active, courier, Instant.EPOCH, balance, List.of(new Declaration(randomUUID(), 100000))));
    }

    @Test void missingUnknownOrReusedCollectionsCannotBecomeRemittanceItems() {
        var one = new Balance(a, 0);
        var both = List.of(one, new Balance(b, 0));
        var view = select(active, courier, Instant.EPOCH, both);
        reject(() -> select(active, courier, Instant.EPOCH, List.of()));
        reject(() -> select(active, courier, Instant.EPOCH, List.of(one, one)));
        reject(() -> select(active, courier, Instant.EPOCH, List.of(new Balance(a, 125000))));
        reject(() -> select(active, courier, Instant.EPOCH,
                List.of(new Balance(new Recorded(a.collectionId(), a.original(), Instant.EPOCH.plusSeconds(1)), 0))));
        reject(() -> new Declaration(a.collectionId(), -1));
        var row = new Declaration(a.collectionId(), 125000);
        reject(() -> recheck(view, active, courier, Instant.EPOCH, both, List.of(row)));
        reject(() -> recheck(view, active, courier, Instant.EPOCH, both, List.of(row, row)));
    }

    @Test void originalSubmissionCanBeMatchedAfterCloseWithoutReopeningTheShift() {
        var balances = List.of(new Balance(a, 25000), new Balance(b, 0));
        var view = select(active, courier, Instant.EPOCH, balances);
        var declared = List.of(new Declaration(b.collectionId(), 125000), new Declaration(a.collectionId(), 100000));
        var closed = new CashierShift(shift, assignmentRef, station, cashier, active.start(), active.end(), false);
        reject(() -> recheck(view, closed, courier, active.end(), balances, declared));
        var key = randomUUID();
        for (var original : List.of(List.of(first, second), List.of(second, first))) {
            assertEquals(request, matchOriginal(courier, station, key, key, view, declared, original));
            reject(() -> matchOriginal(courier, station, key, randomUUID(), view, declared, original));
            reject(() -> matchOriginal(randomUUID(), station, key, key, view, declared, original));
            reject(() -> matchOriginal(courier, randomUUID(), key, key, view, declared, original));
            reject(() -> matchOriginal(courier, station, key, key, view,
                    List.of(new Declaration(b.collectionId(), 100000), new Declaration(a.collectionId(), 125000)), original));
        }
    }

    @Test void recoveryDoesNotGuessWhenOriginalRequestOrAllocationHistoryDiffers() {
        var key = randomUUID();
        var view = select(active, courier, Instant.EPOCH, List.of(new Balance(a, 25000), new Balance(b, 0)));
        var declared = List.of(new Declaration(a.collectionId(), 100000), new Declaration(b.collectionId(), 125000));
        var foreign = new Scope(ref(), shift, assignmentRef, station, courier);
        reject(() -> matchOriginal(courier, station, key, key, view, declared, List.of()));
        reject(() -> matchOriginal(courier, station, key, key, view, declared, List.of(first)));
        reject(() -> matchOriginal(courier, station, key, key, view, declared, List.of(first, first)));
        reject(() -> matchOriginal(courier, station, key, key, view, declared,
                List.of(first, new Outstanding(foreign, b, 0, 125000))));
        reject(() -> matchOriginal(courier, station, key, key, view, declared,
                List.of(new Outstanding(scope, a, 0, 100000), second)));
    }

    @Test void simulatedNotesPreserveResidualAndCanonicalStorageOrder() {
        for (String environment : List.of("TEST", "LOCAL")) {
            var policy = CashierDenominations.require(environment, "SIMULATED_VND_1");
            var amounts = List.of(1L, 1000L, 2000L, 5000L, 10000L, 20000L, 50000L, 100000L, 200000L, 500000L);
            var notes = new java.util.ArrayList<NoteCount>();
            long total = 0;
            for (int i = 0; i < amounts.size(); i++) {
                long quantity = i == 0 ? 999 : i + 1;
                notes.add(new NoteCount(amounts.get(i), quantity));
                total += amounts.get(i) * quantity;
            }
            var counts = policy.quantities(new Observed(x.collectionId(), total, notes));
            assertEquals(List.of(999L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L), counts);
            assertThrows(UnsupportedOperationException.class, counts::clear);
            assertEquals(java.util.Collections.nCopies(10, 0L), policy.quantities(observed(x.collectionId(), 0)));
            assertEquals(List.of(0L, 1L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L),
                    policy.quantities(observed(x.collectionId(), 1000)));
        }
    }

    @Test void unapprovedNotesOrPolicyCannotAuthorizeAValidTotal() {
        for (var note : List.of(new NoteCount(1, 1000), new NoteCount(1, 1001), new NoteCount(3000, 1))) {
            var count = new Observed(x.collectionId(), note.denominationVnd() * note.quantity(), List.of(note));
            reject(() -> compare(active, Instant.EPOCH, scope, cashier, List.of(first), List.of(count)));
        }
        reject(() -> CashierDenominations.require("TEST", "SIMULATED_VND_2"));
        reject(() -> CashierDenominations.require("LOCAL", null));
        reject(() -> CashierDenominations.require(null, "SIMULATED_VND_1"));
        reject(() -> CashierDenominations.require("PRODUCTION", "SIMULATED_VND_1"));
    }

    private static void reject(Runnable call) { assertThrows(IllegalArgumentException.class, call::run); }
    private static Reference ref() { return new Reference(randomUUID(), 1); }
    private Recorded receipt(UUID shipment, Reference obligation) {
        var assignment = ref();
        var attempt = ref();
        var parcel = new ReleasedParcel(randomUUID(), randomUUID(), 2);
        var money = new Money(125000, "VND");
        var terms = new Terms(obligation, shipment, money, "test-v1", List.of(parcel.parcelId()));
        var delivery = new Delivery(shipment, assignment, station, courier, List.of(parcel));
        var proof = new Evidence(attempt, List.of(new ParcelPod(parcel.parcelId(), randomUUID(), attempt, assignment, courier)));
        return new Recorded(randomUUID(), new Confirmation(randomUUID(), terms, delivery,
                new CashAcknowledgement(money, true), proof), Instant.EPOCH);
    }
}
