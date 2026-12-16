package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CodCollectionCheck.ResultCode.*;
import static com.elogistic.backend.finance.internal.domain.CodCollectionCheck.compare;
import static com.elogistic.backend.finance.internal.domain.CodCollectionCheck.compareCount;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodCollectionCheckTests {
    private final UUID shipment = randomUUID(), site = randomUUID(), courier = randomUUID(), key = randomUUID();
    private final Reference assignment = ref(), obligation = ref();
    private final Money amount = new Money(125000, "VND");
    private final ReleasedParcel a = new ReleasedParcel(randomUUID(), randomUUID(), 2);
    private final ReleasedParcel b = new ReleasedParcel(randomUUID(), a.movementId(), 3);
    private final Delivery delivery = new Delivery(shipment, assignment, site, courier, List.of(a, b));
    private final List<UUID> booked = List.of(a.parcelId(), b.parcelId());
    private final Terms terms = new Terms(obligation, shipment, amount, "test-v1", booked);
    private final Pending pending = new Pending(terms, delivery, Method.SIMULATED_CASH);
    private final Reference attempt = ref();
    private final ParcelPod first = new ParcelPod(a.parcelId(), randomUUID(), attempt, assignment, courier);
    private final ParcelPod second = new ParcelPod(b.parcelId(), randomUUID(), attempt, assignment, courier);
    private final Evidence proof = new Evidence(attempt, List.of(first, second));
    private final Confirmation original = command(key, terms, delivery, amount, proof);

    private static Reference ref() { return new Reference(randomUUID(), 1); }
    private static Reference next(Reference ref) { return new Reference(ref.id(), ref.version() + 1); }
    private static Confirmation command(UUID key, Terms terms, Delivery delivery, Money observed, Evidence proof) {
        return new Confirmation(key, terms, delivery, new CashAcknowledgement(observed, true), proof);
    }
    private Recorded recorded() { return new Recorded(randomUUID(), original, Instant.EPOCH); }

    @Test void fullCollectionRequiresMatchingServerTerms() {
        assertEquals(MATCH, compare(pending, original));
        assertEquals(Method.SIMULATED_CASH, original.method());
        assertThrows(NullPointerException.class, () -> new Pending(terms, delivery, null));
        assertThrows(IllegalArgumentException.class, () ->
                new Terms(obligation, shipment, new Money(1, "USD"), "test-v1", booked));
    }

    @Test void amountAndCurrencyAreExactAndPartialNeverClosesTheObligation() {
        for (Money value : List.of(new Money(124999, "VND"), new Money(125001, "VND"), new Money(125000, "USD"))) {
            var wrong = command(key, terms, delivery, value, proof);
            assertEquals(AMOUNT_MISMATCH, compare(pending, wrong));
            assertThrows(IllegalArgumentException.class, () -> new Recorded(randomUUID(), wrong, Instant.EPOCH));
        }
        assertThrows(IllegalArgumentException.class, () -> new Money(0, "VND"));
        assertThrows(IllegalArgumentException.class, () -> new Money(-1, "VND"));
    }

    @Test void changedVersionPolicyOrClientReplacingBothAmountsCannotMatch() {
        for (Terms other : List.of(new Terms(next(obligation), shipment, amount, "test-v1", booked),
                new Terms(obligation, shipment, amount, "test-v2", booked),
                new Terms(obligation, shipment, new Money(1, "VND"), "test-v1", booked))) {
            assertEquals(STALE_TERMS, compare(pending, command(key, other, delivery, other.expected(), proof)));
        }
    }

    @Test void wrongCourierStationAssignmentReleaseAndCustodyAreRejected() {
        var otherRelease = new ReleasedParcel(a.parcelId(), randomUUID(), a.custodyVersion());
        var stale = new ReleasedParcel(b.parcelId(), b.movementId(), 2);
        for (var other : List.of(new Delivery(shipment, assignment, site, randomUUID(), List.of(a, b)),
                new Delivery(shipment, assignment, randomUUID(), courier, List.of(a, b)),
                new Delivery(shipment, next(assignment), site, courier, List.of(a, b)),
                new Delivery(shipment, assignment, site, courier, List.of(otherRelease,
                        new ReleasedParcel(b.parcelId(), otherRelease.movementId(), b.custodyVersion()))),
                new Delivery(shipment, assignment, site, courier, List.of(a, stale)))) {
            assertEquals(WRONG_DELIVERY, compare(new Pending(terms, other, pending.method()), original));
        }
    }

    @Test void foreignShipmentAndDuplicateParcelCannotFormACollection() {
        assertThrows(IllegalArgumentException.class, () -> new Pending(
                new Terms(obligation, randomUUID(), amount, "test-v1", booked), delivery, pending.method()));
        var duplicate = new ReleasedParcel(a.parcelId(), a.movementId(), 4);
        assertThrows(IllegalArgumentException.class, () -> new Delivery(shipment, assignment, site, courier, List.of(a, duplicate)));
        assertThrows(IllegalArgumentException.class, () -> new Delivery(shipment, assignment, site, courier, List.of()));
    }

    @Test void deliveryProofAloneCannotStandInForPaymentEvidence() {
        assertThrows(IllegalArgumentException.class, () -> new CashAcknowledgement(amount, false));
        assertThrows(NullPointerException.class, () -> new Confirmation(key, terms, delivery, null, proof));
        assertThrows(NullPointerException.class, () -> command(key, terms, delivery, amount, null));
        assertThrows(IllegalArgumentException.class, () -> new Recorded(first.podId(), original, Instant.EPOCH));
        assertThrows(IllegalArgumentException.class, () -> new Recorded(attempt.id(), original, Instant.EPOCH));
    }

    @Test void partialReleasedLoadCannotAuthorizeCollectionEvenIfItsPodsMatch() {
        var partial = new Delivery(shipment, assignment, site, courier, List.of(a));
        assertThrows(IllegalArgumentException.class, () -> new Pending(terms, partial, pending.method()));
        assertThrows(IllegalArgumentException.class, () ->
                command(key, terms, partial, amount, new Evidence(attempt, List.of(first))));
        assertThrows(IllegalArgumentException.class, () ->
                new Terms(obligation, shipment, amount, "test-v1", List.of(a.parcelId(), a.parcelId())));
        assertThrows(IllegalArgumentException.class, () ->
                new Terms(obligation, shipment, amount, "test-v1", List.of()));
        assertEquals(UNAVAILABLE, compare(Unavailable.INCOMPLETE, original));
    }

    @Test void everyBookedParcelNeedsOneDistinctAcceptedPod() {
        assertThrows(IllegalArgumentException.class, () -> new Evidence(attempt, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Evidence(attempt, List.of(first, first)));
        var reused = new ParcelPod(b.parcelId(), first.podId(), attempt, assignment, courier);
        assertThrows(IllegalArgumentException.class, () -> new Evidence(attempt, List.of(first, reused)));
        var foreign = new ParcelPod(randomUUID(), randomUUID(), attempt, assignment, courier);
        for (var pods : List.of(List.of(first), List.of(first, foreign), List.of(first, second, foreign)))
            assertThrows(IllegalArgumentException.class, () ->
                    command(key, terms, delivery, amount, new Evidence(attempt, pods)));
    }

    @Test void mixedAttemptCourierOrAssignmentCannotCompleteShipment() {
        for (var other : List.of(new ParcelPod(b.parcelId(), second.podId(), next(attempt), assignment, courier),
                new ParcelPod(b.parcelId(), second.podId(), ref(), assignment, courier),
                new ParcelPod(b.parcelId(), second.podId(), attempt, next(assignment), courier),
                new ParcelPod(b.parcelId(), second.podId(), attempt, assignment, randomUUID()))) {
            assertThrows(IllegalArgumentException.class, () ->
                    command(key, terms, delivery, amount, new Evidence(attempt, List.of(first, other))));
        }
    }

    @Test void singleParcelStillRequiresIndependentCashAcknowledgement() {
        var one = new Delivery(shipment, assignment, site, courier, List.of(a));
        var due = new Terms(obligation, shipment, amount, "test-v1", List.of(a.parcelId()));
        var request = command(key, due, one, amount, new Evidence(attempt, List.of(first)));
        assertEquals(MATCH, compare(new Pending(due, one, pending.method()), request));
        assertEquals(amount, new Recorded(randomUUID(), request, Instant.EPOCH).original().cash().received());
    }

    @Test void sameKeyAndBindingReplayThePersistedCollectionEvenWithReorderedItems() {
        var reversed = new Delivery(shipment, assignment, site, courier, List.of(b, a));
        assertEquals(REPLAY, compare(recorded(), command(key, terms, reversed, amount, new Evidence(attempt, List.of(second, first)))));
        assertThrows(IllegalArgumentException.class, () -> new Recorded(key, original, Instant.EPOCH));
    }

    @Test void changedProofAttemptOrAmountWithOriginalKeyConflicts() {
        var replacement = new ParcelPod(a.parcelId(), randomUUID(), attempt, assignment, courier);
        var changedProof = new Evidence(attempt, List.of(replacement, second));
        var later = next(attempt);
        var changedAttempt = new Evidence(later, List.of(
                new ParcelPod(a.parcelId(), first.podId(), later, assignment, courier),
                new ParcelPod(b.parcelId(), second.podId(), later, assignment, courier)));
        for (var changed : List.of(changedProof, changedAttempt)) {
            assertEquals(KEY_CONFLICT, compare(recorded(), command(key, terms, delivery, amount, changed)));
        }
        assertEquals(KEY_CONFLICT, compare(recorded(), command(key, terms, delivery, new Money(1, "VND"), proof)));
    }

    @Test void anotherKeyDoesNotReopenAnAlreadyCollectedObligation() {
        var other = new Terms(next(obligation), shipment, amount, "test-v1", booked);
        assertEquals(ALREADY_COLLECTED, compare(recorded(), command(randomUUID(), other, delivery, amount, proof)));
        assertEquals(UNAVAILABLE, compare(recorded(), command(randomUUID(),
                new Terms(ref(), shipment, amount, "test-v1", booked), delivery, amount, proof)));
    }

    @Test void missingEvidenceAndMissingSourceNeverYieldPayment() {
        assertEquals(UNAVAILABLE, compare(null, original));
        assertEquals(UNAVAILABLE, compare(pending, null));
        for (var reason : Unavailable.values()) assertEquals(UNAVAILABLE, compare(reason, original));
        assertFalse(original.toString().contains(first.podId().toString()));
        assertFalse(recorded().toString().contains("125000"));
    }

    @Test void shortageRetainsTheOutstandingAmountOnlyForThisCollection() {
        var receipt = recorded();
        var cashier = randomUUID();
        var shortage = compareCount(receipt, receipt.collectionId(), cashier, 0, 100000);
        assertTrue(shortage.discrepancy());
        assertEquals(25000, shortage.outstandingVnd());
        assertEquals(0, shortage.unallocatedVnd());
        var remaining = compareCount(receipt, receipt.collectionId(), cashier, 100000, 25000);
        assertEquals(25000, remaining.dueVnd());
        assertFalse(remaining.discrepancy());
        assertEquals(0, remaining.outstandingVnd());
        assertEquals(125000, compareCount(receipt, receipt.collectionId(), cashier, 0, 0).outstandingVnd());
    }

    @Test void surplusStaysUnallocatedEvenIfAnotherLineIsShortByTheSameAmount() {
        var receipt = recorded();
        var cashier = randomUUID();
        var excess = compareCount(receipt, receipt.collectionId(), cashier, 0, 126000);
        assertTrue(excess.discrepancy());
        assertEquals(1000, excess.unallocatedVnd());
        assertEquals(0, excess.outstandingVnd());
        assertFalse(excess.toString().contains("126000"));
        var other = new CodCollectionCheck.Count(5000, 4000);
        assertEquals(1000, other.outstandingVnd());
        assertTrue(other.discrepancy());
    }

    @Test void rejectsSelfCountingWrongReceiptAndAlreadyCreditedCollection() {
        var receipt = recorded();
        var id = receipt.collectionId();
        assertThrows(IllegalArgumentException.class, () -> compareCount(receipt, id, courier, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> compareCount(receipt, randomUUID(), randomUUID(), 0, 1));
        for (long credited : List.of(-1L, 125000L, 125001L, Long.MAX_VALUE))
            assertThrows(IllegalArgumentException.class, () -> compareCount(receipt, id, randomUUID(), credited, 1));
        assertThrows(IllegalArgumentException.class, () -> compareCount(receipt, id, randomUUID(), 0, -1));
    }

    @Test void releaseCannotUseTheStationInitialCustodyVersion() {
        assertThrows(IllegalArgumentException.class, () -> new ReleasedParcel(a.parcelId(), a.movementId(), 1));
    }

    @Test void twoPhysicalReleaseMovementsCannotFormOneAssignmentLoad() {
        var foreign = new ReleasedParcel(b.parcelId(), randomUUID(), b.custodyVersion());
        assertThrows(IllegalArgumentException.class, () ->
                new Delivery(shipment, assignment, site, courier, List.of(a, foreign)));
    }
}
