package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CashierCountReview.compare;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CashierCountReviewTests {
    private final UUID courier = randomUUID(), cashier = randomUUID(), station = randomUUID();
    private final Reference shift = ref(), request = ref();
    private final Scope scope = new Scope(request, shift, station, courier);
    private final Recorded a = receipt(randomUUID(), ref()), b = receipt(randomUUID(), ref());
    private final Outstanding first = new Outstanding(scope, a, 25000), second = new Outstanding(scope, b, 0);
    private final Observed x = new Observed(a.collectionId(), 100000), y = new Observed(b.collectionId(), 125000);

    @Test void reversedCountsStillMatchTheExactOutstandingReceipts() {
        var result = compare(scope, cashier, List.of(first, second), List.of(y, x));
        assertEquals(scope, result.scope());
        assertEquals(cashier, result.cashierId());
        assertEquals(225000, result.dueVnd());
        assertEquals(225000, result.countedVnd());
        assertEquals(225000, result.allocatableVnd());
        assertFalse(result.discrepancy());
        assertEquals(result.lines(), compare(scope, cashier, List.of(second, first), List.of(x, y)).lines());
        assertThrows(UnsupportedOperationException.class, result.lines()::clear);
        assertFalse(result.lines().toString().contains(a.collectionId().toString()));
        assertFalse(first.toString().contains("25000"));
    }

    @Test void identicalBatchTotalsCannotHideAShortageAndAnExcess() {
        var result = compare(scope, cashier, List.of(first, second), List.of(
                new Observed(x.collectionId(), 91000), new Observed(y.collectionId(), 134000)));
        assertEquals(result.dueVnd(), result.countedVnd());
        assertEquals(216000, result.allocatableVnd());
        assertEquals(9000, result.outstandingVnd());
        assertEquals(9000, result.unallocatedVnd());
        assertTrue(result.discrepancy());
        assertEquals(2, result.lines().stream().filter(l -> l.comparison().discrepancy()).count());
    }

    @Test void zeroCountPreservesDebtAndOverflowsCannotProduceAReview() {
        var result = compare(scope, cashier, List.of(first), List.of(new Observed(x.collectionId(), 0)));
        assertEquals(0, result.allocatableVnd());
        assertEquals(100000, result.outstandingVnd());
        assertThrows(IllegalArgumentException.class, () -> new Observed(x.collectionId(), -1));
        assertThrows(ArithmeticException.class, () -> compare(scope, cashier, List.of(first, second),
                List.of(x, new Observed(y.collectionId(), Long.MAX_VALUE))));
    }

    @Test void rejectsMissingExtraRepeatedOrSubstitutedCountsBeforeAllocation() {
        reject(() -> compare(scope, cashier, List.of(), List.of()));
        reject(() -> compare(scope, cashier, List.of(first, second), List.of(x)));
        reject(() -> compare(scope, cashier, List.of(first), List.of(x, y)));
        reject(() -> compare(scope, cashier, List.of(first, second), List.of(x, x)));
        reject(() -> compare(scope, cashier, List.of(first, first), List.of(x, y)));
        reject(() -> compare(scope, cashier, List.of(first), List.of(y)));
    }

    @Test void duplicateObligationOrShipmentUnderAnotherReceiptIsRejected() {
        for (var duplicate : List.of(receipt(a.original().terms().shipmentId(), ref()),
                receipt(randomUUID(), a.original().terms().obligation()))) {
            reject(() -> compare(scope, cashier, List.of(first, new Outstanding(scope, duplicate, 0)),
                    List.of(x, new Observed(duplicate.collectionId(), 125000))));
        }
    }

    @Test void rejectsSelfCountingAndForeignCourierStationShiftOrRequestVersion() {
        reject(() -> compare(scope, courier, List.of(first), List.of(x)));
        reject(() -> compare(scope, new UUID(0, 0), List.of(first), List.of(x)));
        reject(() -> new Outstanding(new Scope(request, shift, station, randomUUID()), a, 0));
        for (var other : List.of(new Scope(request, shift, randomUUID(), courier),
                new Scope(request, new Reference(shift.id(), 2), station, courier),
                new Scope(new Reference(request.id(), 2), shift, station, courier),
                new Scope(ref(), shift, station, courier))) {
            reject(() -> compare(other, cashier, List.of(first), List.of(x)));
        }
    }

    @Test void alreadyCreditedOrInvalidBalanceRejectsWholeBatch() {
        for (long credited : List.of(-1L, 125000L, 125001L)) {
            reject(() -> compare(scope, cashier, List.of(first, new Outstanding(scope, b, credited)), List.of(x, y)));
        }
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
