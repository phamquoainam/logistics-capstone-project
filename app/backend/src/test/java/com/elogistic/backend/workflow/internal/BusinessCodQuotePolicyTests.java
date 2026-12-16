package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.orders.api.BusinessShipments.Shipment;
import com.elogistic.backend.orders.api.PilotShipments.Parcel;
import com.elogistic.backend.orders.api.ShippingDrafts;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView;
import com.elogistic.backend.pricing.api.BusinessQuotes.Quote;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.workflow.internal.BusinessCodQuotePolicy.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class BusinessCodQuotePolicyTests {
    private final Instant now = Instant.parse("2026-12-16T02:00:00Z");
    private final Policy policy = new Policy(Edition.BUSINESS_COD_CASH_V1, now, now.plusSeconds(600));
    private final UUID merchant = randomUUID(), facility = randomUUID(), draft = randomUUID();
    private final UUID actor = randomUUID(), request = randomUUID(), quoteId = randomUUID();
    private final Quote quote = quote(quoteId, merchant, facility, 1, "STATION", null);
    private final Scope access = new Scope();

    private final class Scope implements BusinessObligations.Access {
        String denied;
        boolean revoked;
        UUID target = facility;
        UUID account = actor;
        public UUID organizationId() { return merchant; }
        public UUID actorAccountId() { return account; }
        public UUID requestId() { return request; }
        public void requireCurrent() { if (revoked) throw new SecurityException(); }
        public void requirePermission(String permission, UUID site) {
            if (permission.equals(denied) || !java.util.Objects.equals(target, site)) throw new SecurityException();
        }
    }

    private Quote quote(UUID id, UUID org, UUID site, long version, String dropOff, UUID used) {
        return new Quote(id, org, site, actor, draft, version, randomUUID(), 1, "test-tariff",
                new PilotQuotes.Route("v1", "A", "B", "test", dropOff),
                List.of(new PilotQuotes.Parcel(100, 50, 40, 10)), List.of(new PilotQuotes.Line(1, 100, 100, 30000)),
                30000, "test", now, now.plusSeconds(900), used);
    }

    private final UUID shipmentId = randomUUID(), key = randomUUID(), first = randomUUID(), second = randomUUID();
    private final Object resource = new Object();
    private final Reference obligation = new Reference(randomUUID(), 1);
    private final ShippingDrafts.Parcel item = new ShippingDrafts.Parcel("Parcel", 1, 100, 50, 40, 10, 400000);
    private final List<Parcel> load = List.of(new Parcel(first, 1, item), new Parcel(second, 2, item));

    private final Selection selection = atQuote(access, booked(null, 1, load).quote(), policy, 125000, now);

    private Shipment booked(UUID consumedBy, long preparationVersion, List<Parcel> parcels) {
        var measured = quote.parcels().getFirst();
        var used = new Quote(quoteId, merchant, facility, actor, draft, 1, quote.contractId(), 1,
                quote.tariffVersion(), quote.route(), List.of(measured, measured),
                List.of(quote.feeLines().getFirst(), new PilotQuotes.Line(2, 100, 100, 30000)),
                60000, quote.taxTreatment(), now, quote.expiresAt(), consumedBy);
        var address = new ShippingDrafts.Address("VN", "Area", "Locality", "Street");
        var contact = new ShippingDrafts.Contact("Test", "0901234567", address);
        var input = new ShippingDrafts.Input(null, null, contact, contact, List.of(item, item));
        return new Shipment(shipmentId, merchant, facility, actor, "test", draft, preparationVersion,
                "CONFIRMED", "NOT_ACCEPTED", input, used, used.totalVnd(), now, parcels);
    }

    private final class Receipt implements BookingView {
        List<Binding> items = List.of(new Binding(second, shipmentId), new Binding(first, shipmentId));
        UUID operation = key;
        boolean live = true;
        Runnable duringRead = () -> {};
        public UUID shipmentId() { return shipmentId; }
        public UUID operationKey() { return operation; }
        public List<Binding> bindings() { duringRead.run(); return items; }
        public void requireCurrent(Object physical) {
            if (physical != resource || !live) throw new IllegalStateException("EXPIRED");
        }
    }

    private Terms terms(long amount, List<UUID> ids) {
        return new Terms(obligation, shipmentId, new Money(amount, "VND"), policy.edition().name(), ids);
    }

    private void check(Receipt receipt, Shipment shipment, Terms terms) {
        requireFreshTerms(resource, access, key, receipt, shipment, policy, selection, terms, now);
    }

    @Test void freshCodMatchesEveryBookedParcelAndTheFrozenAmountOnly() {
        var shipment = booked(shipmentId, 1, load);
        var receipt = new Receipt();
        check(receipt, shipment, terms(125000, List.of(first, second)));
        for (long wrong : List.of(shipment.totalVnd(), item.declaredValueVnd(), 125001L)) {
            assertThrows(IllegalStateException.class, () -> check(receipt, shipment, terms(wrong, List.of(first, second))));
        }
        var oldPolicy = new Terms(obligation, shipmentId, selection.amount(), "OLD", List.of(first, second));
        assertThrows(IllegalStateException.class, () -> check(receipt, shipment, oldPolicy));
        assertThrows(IllegalStateException.class, () -> check(receipt, shipment, terms(125000, List.of(first))));
        var foreign = new Terms(obligation, randomUUID(), selection.amount(), policy.edition().name(), List.of(first, second));
        assertThrows(IllegalStateException.class, () -> check(receipt, shipment, foreign));
    }

    @Test void rejectsDifferentBookingOperationConsumptionAndPostBookingVersion() {
        var receipt = new Receipt();
        var correct = terms(125000, List.of(first, second));
        assertThrows(IllegalStateException.class, () -> check(receipt, booked(null, 1, load), correct));
        assertThrows(IllegalStateException.class, () -> check(receipt, booked(randomUUID(), 1, load), correct));
        assertThrows(IllegalStateException.class, () -> check(receipt, booked(shipmentId, 2, load), correct));
        receipt.operation = randomUUID();
        assertThrows(IllegalStateException.class, () -> check(receipt, booked(shipmentId, 1, load), correct));
    }

    @Test void rejectsDuplicateForeignMissingAndChangedBookingItems() {
        var receipt = new Receipt();
        var shipment = booked(shipmentId, 1, load);
        var correct = terms(125000, List.of(first, second));
        var wrong = new ShippingDrafts.Parcel("Parcel", 1, 101, 50, 40, 10, 400000);
        for (var last : List.of(new Parcel(first, 2, item), new Parcel(second, 1, item), new Parcel(second, 2, wrong))) {
            assertThrows(IllegalStateException.class, () ->
                    check(receipt, booked(shipmentId, 1, List.of(load.getFirst(), last)), correct));
        }
        var one = new Binding(first, shipmentId);
        for (var bindings : List.of(List.of(one), List.of(one, one), List.of(one, new Binding(second, randomUUID())),
                List.of(one, new Binding(randomUUID(), shipmentId)))) {
            receipt.items = bindings;
            assertThrows(IllegalStateException.class, () -> check(receipt, shipment, correct));
        }
    }

    @Test void expiredBookingProofAndLateFinanceRevocationBlockCodTerms() {
        var receipt = new Receipt();
        var shipment = booked(shipmentId, 1, load);
        var correct = terms(125000, List.of(first, second));
        assertThrows(IllegalStateException.class, () ->
                requireFreshTerms(new Object(), access, key, receipt, shipment, policy, selection, correct, now));
        receipt.duringRead = () -> receipt.live = false;
        assertThrows(IllegalStateException.class, () -> check(receipt, shipment, correct));
        receipt.live = true;
        receipt.duringRead = () -> access.denied = "shipment.finance.read";
        assertThrows(SecurityException.class, () -> check(receipt, shipment, correct));
    }

    @Test void recordsOnlyFrozenTermsWithBothInitialSourcesInTheLiveCallback() {
        var receipt = new Receipt();
        var flow = verifiedBaseline(receipt);
        var shipment = booked(shipmentId, 1, load);
        var result = flow.initializeFreshCod(key, shipment, access, selection, "TEST", () -> policy,
                java.time.Clock.fixed(now, java.time.ZoneOffset.UTC), proof -> {
                    var snapshot = proof.requireCurrent(resource, obligation);
                    assertEquals(key, snapshot.operationKey());
                    assertEquals(merchant, snapshot.organizationId());
                    assertEquals(quoteId, snapshot.quoteId());
                    assertEquals("TEST", snapshot.environment());
                    assertEquals(selection.amount(), snapshot.quoted());
                    assertNotEquals(shipment.totalVnd(), snapshot.quoted().minorUnits());
                    assertEquals(terms(125000, List.of(first, second)).bookedParcelIds(), snapshot.parcelIds());
                    return terms(125000, snapshot.parcelIds());
                });
        assertEquals(obligation, result.obligation());
        assertFalse(receipt.live);
    }

    @Test void disabledTerminalCannotSilentlySkipTheNewCodObligation() {
        var terminal = org.mockito.Mockito.mock(TerminalDeliveryFacts.class);
        var flow = new FreshDeliveryBaselineWorkflow(terminal, ignored -> fail("No assignment"));
        assertThrows(IllegalStateException.class, () -> flow.initializeFreshCod(key, booked(shipmentId, 1, load),
                access, selection, "TEST", () -> policy, java.time.Clock.fixed(now, java.time.ZoneOffset.UTC),
                proof -> fail("No obligation")));
    }

    @Test void policyReplacementOrLateRevocationInvalidatesFreshInsertProof() {
        for (boolean revoke : List.of(true, false)) {
            var flow = verifiedBaseline(new Receipt());
            var selected = new java.util.concurrent.atomic.AtomicReference<>(policy);
            access.revoked = false;
            var failure = assertThrows(RuntimeException.class, () -> flow.initializeFreshCod(key,
                    booked(shipmentId, 1, load), access, selection, "TEST", selected::get,
                    java.time.Clock.fixed(now, java.time.ZoneOffset.UTC), proof -> {
                        proof.requireCurrent(resource, obligation);
                        if (revoke) access.revoked = true;
                        else selected.set(new Policy(policy.edition(), policy.from(), policy.until().plusSeconds(1)));
                        proof.requireCurrent(resource, obligation);
                        return fail("Proof no longer valid");
                    }));
            if (revoke) assertInstanceOf(SecurityException.class, failure);
            else assertEquals("COD_REQUOTE_REQUIRED", failure.getMessage());
        }
    }

    private FreshDeliveryBaselineWorkflow verifiedBaseline(Receipt receipt) {
        var terminal = org.mockito.Mockito.mock(TerminalDeliveryFacts.class);
        var initialized = new java.util.concurrent.atomic.AtomicBoolean();
        org.mockito.Mockito.doAnswer(invocation -> {
            java.util.function.Consumer<BookingView> initialize = invocation.getArgument(2);
            try {
                initialize.accept(receipt);
                assertTrue(initialized.get());
            } finally {
                receipt.live = false;
            }
            return null;
        }).when(terminal).initializeFresh(org.mockito.ArgumentMatchers.eq(shipmentId),
                org.mockito.ArgumentMatchers.eq(key), org.mockito.ArgumentMatchers.any());
        receipt.duringRead = () -> assertTrue(initialized.get());
        return new FreshDeliveryBaselineWorkflow(terminal, view -> {
            assertSame(receipt, view);
            assertTrue(initialized.compareAndSet(false, true));
        });
    }

    @Test void oneDongAndTenMillionAreValidIndependentlyOfShippingFee() {
        for (long amount : List.of(1L, 10_000_000L)) {
            var stored = atQuote(access, quote, policy, amount, now);
            assertEquals(new Money(amount, "VND"), atBooking(access, quote, policy, stored, now.plusSeconds(1)));
            assertNotEquals(quote.totalVnd(), stored.amount().minorUnits());
            assertFalse(stored.toString().contains(merchant.toString()));
        }
    }

    @Test void zeroNegativeExcessAndOverflowSizedAmountsAreRejected() {
        for (long invalid : List.of(0L, -1L, 10_000_001L, Long.MAX_VALUE))
            assertThrows(IllegalArgumentException.class, () -> atQuote(access, quote, policy, invalid, now));
    }

    @Test void changingAmountRequiresANewQuoteAndCannotReplaceTheFrozenSelection() {
        var original = atQuote(access, quote, policy, 5000, now);
        var another = quote(randomUUID(), merchant, facility, 1, "STATION", null);
        var changed = atQuote(access, another, policy, 5001, now);
        assertThrows(IllegalStateException.class, () -> atBooking(access, quote, policy, changed, now));
        assertThrows(IllegalStateException.class, () -> atBooking(access, another, policy, original, now));
        assertThrows(IllegalStateException.class, () -> atBooking(access, quote, policy, null, now));
        assertEquals(5000, atBooking(access, quote, policy, original, now).minorUnits());
    }

    @Test void rechecksEveryCurrentPermissionOnQuoteAndBooking() {
        var stored = atQuote(access, quote, policy, 1, now);
        for (String permission : List.of("shipment.draft.read", "shipment.draft.write",
                "shipment.quote", "shipment.book", "shipment.finance.read")) {
            access.denied = permission;
            assertThrows(SecurityException.class, () -> atQuote(access, quote, policy, 1, now));
            assertThrows(SecurityException.class, () -> atBooking(access, quote, policy, stored, now));
        }
        access.denied = null;
        access.revoked = true;
        assertThrows(SecurityException.class, () -> atBooking(access, quote, policy, stored, now));
    }

    @Test void sameMerchantPermissionsCannotSubstituteAnotherQuoteCreator() {
        var selection = atQuote(access, quote, policy, 5000, now);
        access.account = randomUUID();
        assertAll(
                () -> assertThrows(IllegalStateException.class, () -> atQuote(access, quote, policy, 5000, now)),
                () -> assertThrows(IllegalStateException.class, () -> atBooking(access, quote, policy, selection, now)));
        access.account = actor;
        assertEquals(5000, atBooking(access, quote, policy, selection, now).minorUnits());
    }

    @Test void deniesOtherMerchantFacilityAndPreparationRevision() {
        var stored = atQuote(access, quote, policy, 1, now);
        var wrongMerchant = quote(quoteId, randomUUID(), facility, 1, "STATION", null);
        var otherSite = quote(quoteId, merchant, randomUUID(), 1, "STATION", null);
        var changed = quote(quoteId, merchant, facility, 2, "STATION", null);
        assertThrows(IllegalStateException.class, () -> atBooking(access, wrongMerchant, policy, stored, now));
        assertThrows(SecurityException.class, () -> atBooking(access, otherSite, policy, stored, now));
        access.target = otherSite.facilityId();
        assertThrows(IllegalStateException.class, () -> atBooking(access, otherSite, policy, stored, now));
        access.target = facility;
        assertThrows(IllegalStateException.class, () -> atBooking(access, changed, policy, stored, now));
    }

    @Test void requiresAValidUnconsumedDropOffQuoteAndCurrentPolicy() {
        var stored = atQuote(access, quote, policy, 1, now);
        for (var bad : List.of(quote(quoteId, merchant, facility, 1, null, null),
                quote(quoteId, merchant, facility, 1, "  ", null),
                quote(quoteId, merchant, facility, 1, "STATION", randomUUID())))
            assertThrows(IllegalStateException.class, () -> atBooking(access, bad, policy, stored, now));
        var changed = new Policy(policy.edition(), policy.from(), policy.until().plusSeconds(1));
        assertThrows(IllegalStateException.class, () -> atBooking(access, quote, changed, stored, now));
        assertThrows(IllegalStateException.class, () -> atBooking(access, quote, policy, stored, policy.until()));
        assertThrows(IllegalStateException.class, () -> atQuote(access, quote, null, 1, now));
        var active = new Policy(policy.edition(), now, now.plusSeconds(1500));
        assertThrows(IllegalStateException.class, () -> atQuote(access, quote, active, 1, quote.expiresAt()));
    }
}
