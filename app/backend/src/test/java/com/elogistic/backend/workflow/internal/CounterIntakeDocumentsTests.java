package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CounterIntakeReview;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.OperationalSite;
import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.orders.api.CounterBookingReads;
import com.elogistic.backend.orders.api.CounterBookingReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.pricing.api.CounterQuoteReads;
import com.elogistic.backend.pricing.api.CounterQuoteReads.Consumed;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CounterIntakeDocumentsTests {
    private final Object physical = new Object();
    private final Revision transaction = ref(), station = ref(), point = ref();
    private final UUID clerk = randomUUID(), key = randomUUID(), quote = randomUUID(), shipment = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Instant booked = Instant.parse("2026-12-16T06:10:00Z"), now = booked.plusSeconds(600);
    private Scope scope = new Scope(transaction, new Partner(station, randomUUID(), point, ref()), clerk);
    private boolean revoked;
    private int cashReads, projections;
    private CounterBookingReads orders = (access, selected) -> {
        access.requireBooking(physical, selected);
        return booking(scope, true, true, List.of(a, b));
    };
    private CounterQuoteReads pricing = (access, id) -> {
        access.requireQuote(physical, id);
        return consumption(shipment, booked.plusSeconds(1), 43000);
    };
    private CounterFeeReceipts finance = (access, id, version, operation) -> {
        cashReads++;
        access.requireReceipt(physical, id, version, operation);
        return receipt(key, transaction, pointId(), 43000, now);
    };

    private static Revision ref() { return new Revision(randomUUID(), 3); }

    private Optional<UUID> pointId() {
        return scope.counter() instanceof Partner ? Optional.of(point.id()) : Optional.empty();
    }

    private Booking booking(Scope owner, boolean ordinary, boolean nonCod, List<Binding> load) {
        return new Booking(owner, quote, shipment, 43000, ordinary, nonCod, booked, load);
    }

    private Consumed consumption(UUID consumedBy, Instant expiry, long amount) {
        return new Consumed(transaction.id(), transaction.version(), station.id(), pointId(),
                quote, consumedBy, amount, booked.minusSeconds(1), expiry);
    }

    private CommittedCash receipt(UUID original, Revision txn, Optional<UUID> location, long amount, Instant time) {
        return new CommittedCash(randomUUID(), original, txn.id(), txn.version(), station.id(), location,
                quote, shipment, amount, time);
    }

    private void admit(Object resource, Scope issued, UUID operation) {
        assertSame(physical, resource);
        assertEquals(scope, issued);
        assertEquals(key, operation);
        if (revoked) throw new SecurityException("REVOKED");
    }

    private void read() {
        new CounterIntakeDocuments(orders, pricing, finance).read(physical, this::admit, scope, key, now, docs -> {
            projections++;
            assertEquals(List.of(a, b), docs.booking().parcels());
            assertEquals(quote, docs.quote().quote());
            assertEquals(key, docs.receipt().originalKey());
            assertFalse(docs.toString().contains(key.toString()));
            return true;
        });
    }

    @Test void readsStationAndPartnerDocumentsAfterQuoteExpiryWithoutRepricing() {
        read();
        scope = new Scope(transaction, new Station(station), clerk);
        read();
        assertEquals(2, projections);
        assertEquals(2, cashReads);
    }

    @Test void rejectsMissingDuplicateAndForeignBookingParcels() {
        for (List<Binding> load : List.of(List.<Binding>of(), List.of(a, a),
                List.of(a, new Binding(b.parcelId(), randomUUID())), List.of(new Binding(new UUID(0, 0), shipment))))
            assertThrows(IllegalArgumentException.class, () -> booking(scope, true, true, load));
    }

    @Test void deniesAnotherPartnerAssignmentOperatorOrUnsupportedBookingBeforeQuoteLookup() {
        var partner = (Partner) scope.counter();
        var moved = new Partner(station, partner.organization(), point, ref());
        pricing = (access, id) -> fail("Unexpected Pricing read");
        for (var invalid : List.of(booking(new Scope(transaction, moved, clerk), true, true, List.of(a)),
                booking(new Scope(transaction, partner, randomUUID()), true, true, List.of(a)),
                booking(scope, true, false, List.of(a)), booking(scope, false, true, List.of(a)))) {
            orders = (access, selected) -> { access.requireBooking(physical, selected); return invalid; };
            assertThrows(IllegalStateException.class, this::read);
        }
        assertEquals(0, projections);
    }

    @Test void failsBeforePaymentForUnconsumedExpiredOrRepricedQuote() {
        for (var invalid : List.of(consumption(null, now, 43000), consumption(randomUUID(), now, 43000),
                consumption(shipment, booked, 43000), consumption(shipment, now, 43001),
                new Consumed(transaction.id(), 2, station.id(), pointId(), quote, shipment, 43000, booked, now),
                new Consumed(transaction.id(), 3, station.id(), Optional.empty(), quote, shipment, 43000, booked, now))) {
            pricing = (access, id) -> { access.requireQuote(physical, id); return invalid; };
            assertThrows(IllegalStateException.class, this::read);
        }
        assertEquals(0, cashReads);
    }

    @Test void refusesForeignOriginalKeyPointRevisionAmountOrImpossibleReceiptTime() {
        for (var invalid : List.of(receipt(randomUUID(), transaction, pointId(), 43000, now),
                receipt(key, transaction, Optional.empty(), 43000, now),
                receipt(key, transaction, Optional.of(randomUUID()), 43000, now),
                receipt(key, new Revision(transaction.id(), 2), pointId(), 43000, now),
                receipt(key, transaction, pointId(), 42999, now), receipt(key, transaction, pointId(), 43001, now),
                receipt(key, transaction, pointId(), 43000, booked.minusNanos(1)),
                receipt(key, transaction, pointId(), 43000, now.plusNanos(1)))) {
            finance = (access, id, version, operation) -> {
                access.requireReceipt(physical, id, version, operation);
                return invalid;
            };
            assertThrows(IllegalStateException.class, this::read);
        }
        assertEquals(0, projections);
    }

    @Test void missingReceiptOrUncheckedProviderNeverPermitsProjection() {
        finance = (access, id, version, operation) -> {
            access.requireReceipt(physical, id, version, operation);
            return null;
        };
        assertThrows(IllegalStateException.class, this::read);
        finance = (access, id, version, operation) -> receipt(key, transaction, pointId(), 43000, now);
        assertThrows(IllegalStateException.class, this::read);
        assertEquals(0, projections);
    }

    @Test void admissionIsBoundToOriginalThreadResourceAndOneOwnerRead() {
        var leaked = new AtomicReference<CounterQuoteReads.Access>();
        pricing = (access, id) -> {
            leaked.set(access);
            assertThrows(IllegalStateException.class, () -> access.requireQuote(new Object(), id));
            assertThrows(IllegalStateException.class, () -> access.requireQuote(physical, randomUUID()));
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                    () -> access.requireQuote(physical, id))).join();
            access.requireQuote(physical, id);
            return consumption(shipment, now, 43000);
        };
        var owner = finance;
        finance = (access, id, version, operation) -> {
            assertThrows(IllegalStateException.class, () -> leaked.get().requireQuote(physical, quote));
            return owner.byOriginalKey(access, id, version, operation);
        };
        read();
        assertThrows(IllegalStateException.class, () -> leaked.get().requireQuote(physical, quote));
    }

    @Test void revokedBeforeReadDuringMissingPaymentOrDuringProjectionAborts() {
        revoked = true;
        assertThrows(SecurityException.class, this::read);
        assertEquals(0, cashReads);
        revoked = false;
        var source = new CounterIntakeDocuments(orders, pricing, finance);
        assertThrows(SecurityException.class, () -> source.read(physical, this::admit, scope, key, now,
                docs -> { revoked = true; return true; }));
        revoked = false;
        finance = (access, id, version, operation) -> {
            access.requireReceipt(physical, id, version, operation);
            revoked = true;
            return null;
        };
        assertThrows(SecurityException.class, this::read);
        assertEquals(0, projections);
    }

    private final class CounterEvidence implements CounterIntakeReview.Evidence {
        private final CounterIntakeReview.Selection selected = new CounterIntakeReview.Selection(
                transaction, scope.counter(), clerk, key);
        private final OperationalSite site = new OperationalSite(station.id(), "TEST", "Test", "STATION", "ACTIVE",
                station.version(), List.of("SITE_READ"), booked.minusSeconds(120), null);
        private UUID actor = clerk;
        private boolean consent = true;
        private List<Binding> observed = List.of(b, a);
        private int scanReads;

        @Override public CounterIntakeReview.Admitted requireCurrent(Object resource, CounterIntakeReview.Selection input) {
            assertEquals(selected, input);
            admit(resource, input.scope(), input.paymentKey());
            return new CounterIntakeReview.Admitted("TEST", actor, input.counter(), site, now);
        }
        @Override public CounterIntakeReview.Verification verification(Revision id) {
            assertEquals(transaction, id);
            return new CounterIntakeReview.Verification(selected, true, consent, booked.minusSeconds(5));
        }
        @Override public List<Binding> observedParcels(Revision id) {
            assertEquals(transaction, id);
            scanReads++;
            return observed;
        }
        CounterIntakeReview.Result review() {
            return CounterIntakeWorkflow.review(physical, selected, this,
                    new CounterIntakeDocuments(orders, pricing, finance));
        }
    }

    @Test void dispatchMatchesBothLocationsAndRejectsPartialScansAgainstTheOfficialLoad() {
        for (var counter : List.of(scope.counter(), new Station(station))) {
            scope = new Scope(transaction, counter, clerk);
            var lane = new CounterEvidence();
            assertEquals(CounterIntakeReview.Result.EVIDENCE_MATCH, lane.review());
            lane.observed = List.of(a);
            assertEquals(CounterIntakeReview.Result.PARCEL_MISMATCH, lane.review());
            assertEquals(2, lane.scanReads);
        }
        assertEquals(4, cashReads);
    }

    @Test void dispatchChecksConsentAndActorBeforeAnyDocumentRead() {
        var lane = new CounterEvidence();
        orders = (access, issued) -> fail("Unexpected booking lookup");
        lane.consent = false;
        assertEquals(CounterIntakeReview.Result.VERIFICATION_REQUIRED, lane.review());
        lane.actor = randomUUID();
        assertEquals(CounterIntakeReview.Result.SCOPE_CHANGED, lane.review());
        assertEquals(0, lane.scanReads);
    }

    @Test void dispatchRejectsChangedClerkDuringReceiptLookupBeforeReadingScans() {
        var lane = new CounterEvidence();
        var original = finance;
        finance = (access, id, version, operation) -> {
            var paid = original.byOriginalKey(access, id, version, operation);
            lane.actor = randomUUID();
            return paid;
        };
        assertThrows(IllegalStateException.class, lane::review);
        assertEquals(1, cashReads);
        assertEquals(0, lane.scanReads);
    }

    @Test void dispatchRejectsPaymentFromAnotherOperationWithoutReadingScans() {
        var lane = new CounterEvidence();
        finance = (access, id, version, operation) -> {
            access.requireReceipt(physical, id, version, operation);
            return receipt(randomUUID(), transaction, pointId(), 43000, now);
        };
        assertThrows(IllegalStateException.class, lane::review);
        assertEquals(0, lane.scanReads);
    }

    private final class CashAdmission implements CounterIntakeDocuments.PaymentAdmission {
        private final UUID cashier = randomUUID();
        private boolean consent = true;
        @Override public UUID actor() { return cashier; }
        @Override public Instant now() { return now; }
        @Override public CounterIntakeReview.Verification verified() {
            var evidence = new CounterEvidence();
            evidence.consent = consent;
            return evidence.verification(transaction);
        }
        @Override public void requireCurrent(Object resource, Scope issued, UUID operation) {
            admit(resource, issued, operation);
        }
    }

    private final CashAdmission cashier = new CashAdmission();
    private final Command cash = new Command(randomUUID(), key, 43000);

    private CommittedCash collect(Command command, CounterFreightPayments payments) {
        return new CounterIntakeDocuments(orders, pricing, finance)
                .collect(physical, cashier, scope, command, payments);
    }

    @Test void collectsOnlyAgainstConfirmedStationBookingAndConsumedQuote() {
        scope = new Scope(transaction, new Station(station), clerk);
        var expected = receipt(key, transaction, pointId(), 43000, now);
        var escaped = new AtomicReference<CounterFreightPayments.Access>();
        assertSame(expected, collect(cash, (access, command) -> {
            escaped.set(access);
            assertEquals(cash, command);
            assertEquals(new CounterFreightPayments.Binding(cashier.actor(), transaction.id(), transaction.version(),
                    station.id(), quote, shipment, 43000), access.requireCurrent(physical, command));
            return expected;
        }));
        assertThrows(IllegalStateException.class, () -> escaped.get().requireCurrent(physical, cash));
        assertEquals(0, cashReads);
    }

    @Test void blocksPartnerWrongAmountMissingConsentAndForeignConsumptionBeforeCollection() {
        CounterFreightPayments forbidden = (access, command) -> fail("unexpected collection");
        assertThrows(SecurityException.class, () -> collect(cash, forbidden));
        scope = new Scope(transaction, new Station(station), clerk);
        assertThrows(SecurityException.class, () -> collect(new Command(cash.obligation(), key, 43001), forbidden));
        cashier.consent = false;
        assertThrows(SecurityException.class, () -> collect(cash, forbidden));
        cashier.consent = true;
        pricing = (access, id) -> {
            access.requireQuote(physical, id);
            return consumption(randomUUID(), now, 43000);
        };
        assertThrows(IllegalStateException.class, () -> collect(cash, forbidden));
    }

    @Test void collectionFailsClosedOnChangedCommandResourceOrRevocation() {
        scope = new Scope(transaction, new Station(station), clerk);
        for (var altered : List.of(new Command(randomUUID(), key, 43000),
                new Command(cash.obligation(), randomUUID(), 43000), new Command(cash.obligation(), key, 42999))) {
            assertThrows(IllegalStateException.class, () -> collect(cash, (access, issued) -> {
                access.requireCurrent(physical, issued);
                assertThrows(IllegalStateException.class, () -> access.requireCurrent(physical, altered));
                return receipt(key, transaction, pointId(), 43000, now);
            }));
        }
        assertThrows(IllegalStateException.class, () -> collect(cash, (access, issued) -> {
            access.requireCurrent(new Object(), issued);
            return null;
        }));
        assertThrows(SecurityException.class, () -> collect(cash, (access, issued) -> {
            access.requireCurrent(physical, issued);
            revoked = true;
            return receipt(key, transaction, pointId(), 43000, now);
        }));
    }

    @Test void uncertainOrMismatchedCashCanOnlyBeRecoveredWithTheOriginalKey() {
        scope = new Scope(transaction, new Station(station), clerk);
        assertThrows(IllegalStateException.class, () -> collect(cash, (access, issued) -> {
            access.requireCurrent(physical, issued);
            return receipt(randomUUID(), transaction, pointId(), 43000, now);
        }));
        assertThrows(IllegalStateException.class, () -> collect(cash, (access, issued) -> {
            access.requireCurrent(physical, issued);
            return null;
        }));
        assertEquals(0, cashReads);
        read();
        assertEquals(1, cashReads);
    }
}
