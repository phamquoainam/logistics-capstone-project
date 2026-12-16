package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.*;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CodCollectionCheck.ResultCode.*;
import static com.elogistic.backend.finance.internal.domain.CodCollectionCheck.compare;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodCollectionCheckTests {
    private final UUID shipment = randomUUID(), site = randomUUID(), courier = randomUUID(), key = randomUUID();
    private final Reference assignment = ref(), obligation = ref();
    private final Money amount = new Money(125000, "VND");
    private final Terms terms = new Terms(obligation, shipment, amount, "test-v1");
    private final ReleasedParcel a = new ReleasedParcel(randomUUID(), randomUUID(), 2);
    private final ReleasedParcel b = new ReleasedParcel(randomUUID(), randomUUID(), 3);
    private final Delivery delivery = new Delivery(shipment, assignment, site, courier, List.of(a, b));
    private final Pending pending = new Pending(terms, delivery, Set.of("test-method"));
    private final Evidence proof = new Evidence(ref(), randomUUID(), randomUUID());
    private final Confirmation original = command(key, terms, delivery, amount, proof);

    private static Reference ref() { return new Reference(randomUUID(), 1); }
    private static Reference next(Reference ref) { return new Reference(ref.id(), ref.version() + 1); }
    private static Confirmation command(UUID key, Terms terms, Delivery delivery, Money observed, Evidence proof) {
        return new Confirmation(key, terms, delivery, observed, "test-method", proof);
    }
    private Recorded recorded() { return new Recorded(randomUUID(), original, Instant.EPOCH); }

    @Test void fullCollectionRequiresMatchingServerTerms() {
        assertEquals(MATCH, compare(pending, original));
        assertEquals(METHOD_NOT_ALLOWED, compare(new Pending(terms, delivery, Set.of("different")), original));
        assertThrows(IllegalArgumentException.class, () -> new Pending(terms, delivery, Set.of()));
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
        for (Terms other : List.of(new Terms(next(obligation), shipment, amount, "test-v1"),
                new Terms(obligation, shipment, amount, "test-v2"),
                new Terms(obligation, shipment, new Money(1, "VND"), "test-v1"))) {
            assertEquals(STALE_TERMS, compare(pending, command(key, other, delivery, other.expected(), proof)));
        }
    }

    @Test void wrongCourierStationAssignmentReleaseAndCustodyAreRejected() {
        var otherRelease = new ReleasedParcel(a.parcelId(), randomUUID(), a.custodyVersion());
        var stale = new ReleasedParcel(b.parcelId(), b.movementId(), 1);
        for (var other : List.of(new Delivery(shipment, assignment, site, randomUUID(), List.of(a, b)),
                new Delivery(shipment, assignment, randomUUID(), courier, List.of(a, b)),
                new Delivery(shipment, next(assignment), site, courier, List.of(a, b)),
                new Delivery(shipment, assignment, site, courier, List.of(otherRelease, b)),
                new Delivery(shipment, assignment, site, courier, List.of(a, stale)),
                new Delivery(shipment, assignment, site, courier, List.of(a)))) {
            assertEquals(WRONG_DELIVERY, compare(pending, command(key, terms, other, amount, proof)));
        }
    }

    @Test void foreignShipmentAndDuplicateParcelCannotFormACollection() {
        assertThrows(IllegalArgumentException.class, () -> new Pending(
                new Terms(obligation, randomUUID(), amount, "test-v1"), delivery, pending.methods()));
        var duplicate = new ReleasedParcel(a.parcelId(), randomUUID(), 4);
        assertThrows(IllegalArgumentException.class, () -> new Delivery(shipment, assignment, site, courier, List.of(a, duplicate)));
        assertThrows(IllegalArgumentException.class, () -> new Delivery(shipment, assignment, site, courier, List.of()));
    }

    @Test void deliveryProofAloneCannotStandInForPaymentEvidence() {
        assertThrows(IllegalArgumentException.class, () -> new Evidence(ref(), proof.podId(), proof.podId()));
        assertThrows(IllegalArgumentException.class, () -> new Evidence(ref(), proof.podId(), null));
        assertThrows(NullPointerException.class, () -> command(key, terms, delivery, amount, null));
    }

    @Test void sameKeyAndBindingReplayThePersistedCollectionEvenWithReorderedItems() {
        var reversed = new Delivery(shipment, assignment, site, courier, List.of(b, a));
        assertEquals(REPLAY, compare(recorded(), command(key, terms, reversed, amount, proof)));
        assertThrows(IllegalArgumentException.class, () -> new Recorded(key, original, Instant.EPOCH));
    }

    @Test void changedProofAttemptOrAmountWithOriginalKeyConflicts() {
        for (var changed : List.of(new Evidence(proof.attempt(), proof.podId(), randomUUID()),
                new Evidence(proof.attempt(), randomUUID(), proof.collectionProofId()),
                new Evidence(next(proof.attempt()), proof.podId(), proof.collectionProofId()))) {
            assertEquals(KEY_CONFLICT, compare(recorded(), command(key, terms, delivery, amount, changed)));
        }
        assertEquals(KEY_CONFLICT, compare(recorded(), command(key, terms, delivery, new Money(1, "VND"), proof)));
    }

    @Test void anotherKeyDoesNotReopenAnAlreadyCollectedObligation() {
        var other = new Terms(next(obligation), shipment, amount, "test-v1");
        assertEquals(ALREADY_COLLECTED, compare(recorded(), command(randomUUID(), other, delivery, amount, proof)));
        assertEquals(UNAVAILABLE, compare(recorded(), command(randomUUID(),
                new Terms(ref(), shipment, amount, "test-v1"), delivery, amount, proof)));
    }

    @Test void missingEvidenceAndMissingSourceNeverYieldPayment() {
        assertEquals(UNAVAILABLE, compare(null, original));
        assertEquals(UNAVAILABLE, compare(pending, null));
        for (var reason : Unavailable.values()) assertEquals(UNAVAILABLE, compare(reason, original));
        assertFalse(original.toString().contains(proof.podId().toString()));
        assertFalse(recorded().toString().contains("125000"));
    }
}
