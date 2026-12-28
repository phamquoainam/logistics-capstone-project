package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.OperationalStationIntake.OperationalSite;
import com.elogistic.backend.dispatch.api.CounterIntakeReview;
import com.elogistic.backend.dispatch.api.CounterIntakeReview.*;
import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.api.CounterIntakeReview.Result.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CounterIntakeReviewTests implements Evidence, Documents {
    private final Object resource = new Object();
    private final Instant now = Instant.parse("2026-12-16T03:00:00Z");
    private final Revision station = ref(), point = ref(), assignment = ref(), transaction = ref();
    private final UUID org = randomUUID(), clerk = randomUUID(), key = randomUUID();
    private final UUID quote = randomUUID(), shipment = randomUUID(), receipt = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Partner partner = new Partner(station, org, point, assignment);
    private final Station direct = new Station(station);
    private final OperationalSite site = site("STATION", "ACTIVE", now.plusSeconds(1));
    private Selection selected;
    private Admitted admitted;
    private Verification verification;
    private ConsumedQuote consumed;
    private Booking booking;
    private CashReceipt payment;
    private List<Binding> observed;
    private int checks, reads, cashReads, parcelReads;
    private boolean revoke, revokeDuringCash;

    private static Revision ref() { return new Revision(randomUUID(), 1); }
    private OperationalSite site(String type, String state, Instant end) {
        return new OperationalSite(station.id(), "TEST", "Test", type, state, station.version(),
                List.of("SITE_READ", "STATION_INTAKE"), now.minusSeconds(100), end);
    }

    private void prepare(Counter counter) {
        selected = new Selection(transaction, counter, clerk, key);
        admitted = new Admitted("TEST", clerk, counter, site, now);
        verification = new Verification(selected, true, true, now.minusSeconds(20));
        consumed = new ConsumedQuote(transaction, counter, quote, shipment, 43000);
        booking = new Booking(selected.scope(), quote, shipment, 43000, true, true,
                now.minusSeconds(10), List.of(a, b));
        payment = new CashReceipt(receipt, key, transaction, counter, quote, shipment, 43000, now);
        observed = List.of(b, a);
    }

    @Override public Admitted requireCurrent(Object physical, Selection input) {
        if (resource != physical || (revoke && parcelReads > 0) || (revokeDuringCash && cashReads > 0)) throw new IllegalStateException("REVOKED");
        assertEquals(selected, input);
        checks++;
        return admitted;
    }
    @Override public Verification verification(Revision id) {
        assertEquals(transaction, id);
        reads++;
        return verification;
    }
    @Override public Booking booking(Revision id) { assertEquals(transaction, id); return booking; }
    @Override public ConsumedQuote consumed(Revision id, UUID ref) {
        assertEquals(transaction, id);
        assertEquals(quote, ref);
        return consumed;
    }
    @Override public CashReceipt cashReceipt(Revision id, UUID original) {
        assertEquals(transaction, id);
        assertEquals(key, original);
        cashReads++;
        return payment;
    }
    @Override public List<Binding> observedParcels(Revision id) {
        assertEquals(transaction, id);
        parcelReads++;
        return observed;
    }
    private Result check() { return CounterIntakeReview.check(resource, selected, this, (current, projection) -> projection.accept(this)); }

    @Test void independentlyMatchesBothStaffedCountersWithoutCreatingAGuestOrChargingAgain() {
        for (Counter counter : List.of(direct, partner)) {
            prepare(counter);
            assertEquals(EVIDENCE_MATCH, check());
            assertEquals(EVIDENCE_MATCH, check());
        }
        assertEquals(8, checks);
        assertEquals(4, cashReads);
        assertEquals(4, parcelReads);
    }

    @Test void foreignPointOrganizationOrReplacedAssignmentStopsBeforeAnyEvidenceRead() {
        prepare(partner);
        for (var wrong : List.of(direct, new Partner(station, randomUUID(), point, assignment),
                new Partner(station, org, ref(), assignment), new Partner(station, org, point, ref()),
                new Partner(station, org, point, new Revision(assignment.id(), 2)),
                new Partner(ref(), org, point, assignment))) {
            admitted = new Admitted("TEST", clerk, wrong, site, now);
            assertEquals(SCOPE_CHANGED, check());
        }
        admitted = new Admitted("TEST", randomUUID(), partner, site, now);
        assertEquals(SCOPE_CHANGED, check());
        assertEquals(0, reads);
    }

    @Test void missingPartnerBindingOrExpiredStationNeverFallsBackToTheCarrier() {
        assertThrows(NullPointerException.class, () -> new Partner(station, org, point, null));
        prepare(direct);
        for (var wrong : List.of(site("HUB", "ACTIVE", null), site("STATION", "INACTIVE", null),
                site("STATION", "ACTIVE", now))) {
            admitted = new Admitted("TEST", clerk, direct, wrong, now);
            assertEquals(SCOPE_CHANGED, check());
        }
        admitted = new Admitted("PRODUCTION", clerk, direct, site, now);
        assertEquals(SCOPE_CHANGED, check());
        admitted = null;
        assertEquals(SCOPE_CHANGED, check());
        assertEquals(0, reads);
    }

    @Test void missingConsentOrContactAndReusedVerificationNeverReachBookingOrPayment() {
        prepare(direct);
        for (var invalid : List.of(new Verification(selected, false, true, now),
                new Verification(selected, true, false, now),
                new Verification(new Selection(ref(), direct, clerk, key), true, true, now),
                new Verification(new Selection(transaction, partner, clerk, key), true, true, now))) {
            verification = invalid;
            assertEquals(VERIFICATION_REQUIRED, check());
        }
        verification = null;
        assertEquals(VERIFICATION_REQUIRED, check());
        assertEquals(0, cashReads);
    }

    @Test void rejectCodUnverifiedGoodsAndInvalidBookingBeforeReadingCash() {
        prepare(direct);
        assertThrows(IllegalArgumentException.class, () -> new Booking(selected.scope(), quote, shipment,
                43000, true, true, now, List.of(a, a)));
        for (var wrong : List.of(
                new Booking(selected.scope(), quote, shipment, 43000, false, true, now, List.of(a)),
                new Booking(selected.scope(), quote, shipment, 43000, true, false, now, List.of(a)),
                new Booking(new Scope(transaction, partner, clerk), quote, shipment, 43000, true, true, now, List.of(a, b)),
                new Booking(selected.scope(), quote, shipment, 43000, true, true, now.minusSeconds(21), List.of(a)))) {
            booking = wrong;
            assertEquals(BOOKING_MISMATCH, check());
        }
        assertEquals(0, cashReads);
    }

    @Test void quoteMustBeConsumedForThisTransactionCounterShipmentAndAmount() {
        prepare(partner);
        for (var wrong : List.of(new ConsumedQuote(ref(), partner, quote, shipment, 43000),
                new ConsumedQuote(transaction, direct, quote, shipment, 43000),
                new ConsumedQuote(transaction, partner, randomUUID(), shipment, 43000),
                new ConsumedQuote(transaction, partner, quote, randomUUID(), 43000),
                new ConsumedQuote(transaction, partner, quote, shipment, 42999))) {
            consumed = wrong;
            assertEquals(BOOKING_MISMATCH, check());
        }
        consumed = null;
        assertEquals(BOOKING_MISMATCH, check());
        assertEquals(0, cashReads);
    }

    @Test void missingOrConflictingCashReceiptStopsBeforePhysicalReview() {
        prepare(partner);
        for (var wrong : List.of(new CashReceipt(receipt, key, transaction, direct, quote, shipment, 43000, now),
                new CashReceipt(receipt, randomUUID(), transaction, partner, quote, shipment, 43000, now),
                new CashReceipt(receipt, key, ref(), partner, quote, shipment, 43000, now),
                new CashReceipt(receipt, key, transaction, partner, randomUUID(), shipment, 43000, now),
                new CashReceipt(receipt, key, transaction, partner, quote, randomUUID(), 43000, now),
                new CashReceipt(receipt, key, transaction, partner, quote, shipment, 42999, now),
                new CashReceipt(receipt, key, transaction, partner, quote, shipment, 43001, now),
                new CashReceipt(receipt, key, transaction, partner, quote, shipment, 43000, now.minusSeconds(11)),
                new CashReceipt(receipt, key, transaction, partner, quote, shipment, 43000, now.plusSeconds(1)))) {
            payment = wrong;
            assertEquals(PAYMENT_UNRESOLVED, check());
        }
        payment = null;
        assertEquals(PAYMENT_UNRESOLVED, check());
        assertEquals(0, parcelReads);
    }

    @Test void requireAllAndOnlyTheBookedParcelBindings() {
        prepare(direct);
        for (var wrong : List.of(List.of(a), List.of(b, b), List.of(a, new Binding(b.parcelId(), randomUUID())),
                List.of(a, b, new Binding(randomUUID(), shipment)))) {
            observed = wrong;
            assertEquals(PARCEL_MISMATCH, check());
        }
        observed = null;
        assertEquals(UNAVAILABLE, check());
    }

    @Test void revocationWhileLookingUpMissingCashHidesThePaymentResult() {
        prepare(partner);
        payment = null;
        revokeDuringCash = true;
        assertThrows(IllegalStateException.class, this::check);
        assertEquals(1, cashReads);
        assertEquals(0, parcelReads);
    }

    @Test void missingRepeatedAndEscapedProjectionsCannotAuthorizeAnotherParcelRead() {
        prepare(direct);
        var retained = new java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<Documents>>();
        assertEquals(UNAVAILABLE, CounterIntakeReview.check(resource, selected, this,
                (current, projection) -> retained.set(projection)));
        assertThrows(IllegalStateException.class, () -> retained.get().accept(this));
        assertEquals(0, parcelReads);
        assertThrows(IllegalStateException.class, () -> CounterIntakeReview.check(resource, selected, this,
                (current, projection) -> {
                    projection.accept(this);
                    projection.accept(this);
                }));
        assertEquals(1, parcelReads);
    }

    @Test void workerThreadCannotReuseTheIssuingThreadsProjection() {
        prepare(partner);
        assertEquals(UNAVAILABLE, CounterIntakeReview.check(resource, selected, this,
                (current, projection) -> java.util.concurrent.CompletableFuture.runAsync(() ->
                        assertThrows(IllegalStateException.class, () -> projection.accept(this))).join()));
        assertEquals(0, parcelReads);
    }

    @Test void changedTransactionAndRevocationAbortEvenWithMatchingPayment() {
        prepare(partner);
        assertThrows(IllegalStateException.class, () -> CounterIntakeReview.check(new Object(), selected, this, (current, projection) -> projection.accept(this)));
        assertEquals(0, reads);
        revoke = true;
        assertThrows(IllegalStateException.class, this::check);
        assertEquals(1, parcelReads);
    }
}
