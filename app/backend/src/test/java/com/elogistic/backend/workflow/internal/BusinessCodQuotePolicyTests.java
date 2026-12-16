package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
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
