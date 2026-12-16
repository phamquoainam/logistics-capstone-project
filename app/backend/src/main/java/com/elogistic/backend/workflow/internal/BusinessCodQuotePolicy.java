package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.pricing.api.BusinessQuotes.Quote;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Additional checks for a new Business COD Drop-off only. Pricing must already
 * have resolved the real route, parcels, tariff, contract and usable Quote.
 * The original-key receipt path precedes these new-Booking checks.
 */
final class BusinessCodQuotePolicy {
    private BusinessCodQuotePolicy() {}

    /** Limits belong to the approved policy edition, never to the generic money type. */
    enum Edition {
        BUSINESS_COD_CASH_V1(10_000_000L);

        final long maximumVnd;
        Edition(long maximumVnd) { this.maximumVnd = maximumVnd; }
    }

    /** Resolved by the server for the environment and service. No default policy. */
    record Policy(Edition edition, Instant from, Instant until) {
        Policy {
            if (edition == null || from == null || until == null || !from.isBefore(until))
                throw new IllegalArgumentException("COD_POLICY_INVALID");
        }
        boolean applies(Instant at) {
            return at != null && !at.isBefore(from) && at.isBefore(until);
        }
    }

    /** Retained with the immutable Quote. Never deserialize this object from a Booking body. */
    record Selection(UUID organizationId, UUID facilityId, Reference preparation, UUID quoteId,
                     Money amount, Policy policy) {
        Selection {
            requireId(organizationId);
            if (facilityId != null) requireId(facilityId);
            Objects.requireNonNull(preparation);
            requireId(quoteId);
            Objects.requireNonNull(policy);
            if (amount == null || !"VND".equals(amount.currency()) || amount.minorUnits() > policy.edition().maximumVnd)
                throw new IllegalArgumentException("COD_AMOUNT_INVALID");
        }
        @Override public String toString() { return "BusinessCodSelection[redacted]"; }
    }

    /** Merchant input is permitted only when issuing the Quote, never when collecting. */
    static Selection atQuote(BusinessObligations.Access access, Quote quote, Policy policy,
                             long requestedVnd, Instant serverNow) {
        requireCurrent(access, quote, policy, serverNow);
        return new Selection(quote.organizationId(), quote.facilityId(),
                new Reference(quote.preparationId(), quote.preparationVersion()), quote.id(),
                new Money(requestedVnd, "VND"), policy);
    }

    /** Use only the server-stored selection. A changed amount requires a new Quote. */
    static Money atBooking(BusinessObligations.Access access, Quote quote, Policy policy,
                           Selection stored, Instant serverNow) {
        requireCurrent(access, quote, policy, serverNow);
        if (stored == null || !stored.quoteId().equals(quote.id())
                || !stored.organizationId().equals(quote.organizationId())
                || !Objects.equals(stored.facilityId(), quote.facilityId())
                || !stored.preparation().equals(new Reference(quote.preparationId(), quote.preparationVersion()))
                || !stored.policy().equals(policy))
            throw new IllegalStateException("COD_REQUOTE_REQUIRED");
        return stored.amount();
    }

    private static void requireCurrent(BusinessObligations.Access access, Quote quote, Policy policy, Instant now) {
        access.requireCurrent();
        // Match BusinessQuotes.consume before accepting or disclosing an amount.
        if (quote == null || quote.organizationId() == null || !quote.organizationId().equals(access.organizationId())
                || quote.creatorAccountId() == null || !quote.creatorAccountId().equals(access.actorAccountId()))
            throw new IllegalStateException("COD_SCOPE_INVALID");
        UUID facility = quote.facilityId();
        access.requirePermission("shipment.draft.read", facility);
        access.requirePermission("shipment.draft.write", facility);
        access.requirePermission("shipment.quote", facility);
        access.requirePermission("shipment.book", facility);
        access.requirePermission("shipment.finance.read", facility);
        if (policy == null || !policy.applies(now) || !policy.applies(quote.createdAt())
                || now.isBefore(quote.createdAt()) || quote.expiresAt() == null || !now.isBefore(quote.expiresAt())
                || quote.consumedBy() != null || quote.route() == null
                || quote.route().dropOffCode() == null || quote.route().dropOffCode().isBlank())
            throw new IllegalStateException("COD_QUOTE_UNAVAILABLE");
        access.requireCurrent();
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("COD_ID_REQUIRED");
    }
}
