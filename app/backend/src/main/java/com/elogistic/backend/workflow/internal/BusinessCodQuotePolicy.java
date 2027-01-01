package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.BusinessObligations;
import com.elogistic.backend.finance.api.CourierCodCollections.Money;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierCodCollections.Terms;
import com.elogistic.backend.orders.api.BusinessShipments.Shipment;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.BookingView;
import com.elogistic.backend.pricing.api.BusinessQuotes;
import java.util.function.Supplier;
import com.elogistic.backend.pricing.api.BusinessQuotes.Quote;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Additional checks for a new Business COD booking. Pricing must already
 * have resolved the real route, parcels, tariff, contract and usable Quote.
 * The original-key receipt path precedes these new-Booking checks.
 */
final class BusinessCodQuotePolicy {
    private BusinessCodQuotePolicy() {}

    /** Limits belong to the approved policy edition, never to the generic money type. */
    enum Edition {
        BUSINESS_COD_CASH_V1(10_000_000L), PERSONAL_COD_CASH_V1(5_000_000L);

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

    /** Supplied by server configuration. No default edition, tenant, amount or activation. */
    static BusinessQuotes.CodPolicy pricing(String environment, Supplier<Policy> policies) {
        return pricing(environment,policies,() -> false);
    }
    static BusinessQuotes.CodPolicy pricing(String environment, Supplier<Policy> policies,
                                             java.util.function.BooleanSupplier unified) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || policies == null)
            throw new IllegalArgumentException("COD_POLICY_INVALID");
        return new BusinessQuotes.CodPolicy() {
            private BusinessObligations.Access finance(BusinessQuotes.Access access) {
                if (!(access instanceof BusinessObligations.Access authorized))
                    throw new IllegalStateException("COD_SCOPE_INVALID");
                return authorized;
            }
            public BusinessQuotes.CodSelection issue(BusinessQuotes.Access access, Quote priced, long amount, Instant now) {
                if (priced.pickupSelection() != null && !unified.getAsBoolean())
                    throw new IllegalStateException("COD_PICKUP_DISABLED");
                var issued = atQuote(finance(access), priced, policies.get(), amount, now);
                var policy = issued.policy();
                return new BusinessQuotes.CodSelection(issued.amount().minorUnits(), issued.amount().currency(),
                        policy.edition().name(), environment, policy.from(), policy.until());
            }
            public void requireReadable(BusinessQuotes.Access access, Quote stored) {
                var scope = finance(access);
                requireScope(scope, stored);
                var terms = stored.codSelection();
                if (stored.pickupSelection() != null && !unified.getAsBoolean()) throw new IllegalStateException("COD_PICKUP_DISABLED");
                if (terms == null || !environment.equals(terms.environment()) || policies.get() == null)
                    throw new IllegalStateException("COD_QUOTE_UNAVAILABLE");
                selection(stored, environment);
                scope.requireCurrent();
            }
            public void requireBookable(BusinessQuotes.Access access, Quote stored, Instant now) {
                requireReadable(access, stored);
                atBooking(finance(access), stored, policies.get(), selection(stored, environment), now);
            }
        };
    }

    /** Resolve only the approved fresh COD baseline. No change to non-COD eligibility. */
    static java.util.function.Function<BusinessQuotes.CodSelection,
            java.util.Optional<com.elogistic.backend.orders.api.DeliveryRestrictionReads.Policy>>
    restrictions(String environment, Supplier<Policy> policies, java.time.Clock clock) {
        return terms -> {
            var active = policies.get();
            if (active == null || !active.applies(clock.instant()) || !terms.environment().equals(environment)
                    || !terms.policyVersion().equals(active.edition().name())
                    || !terms.validFrom().equals(active.from()) || !terms.validUntil().equals(active.until())
                    || terms.amountVnd() > active.edition().maximumVnd) return java.util.Optional.empty();
            return java.util.Optional.of(new com.elogistic.backend.orders.api.DeliveryRestrictionReads.Policy(
                    active.edition().name(), "1"));
        };
    }

    /** Reconstitute from Pricing's stored row, never from a client echo. */
    static Selection selection(Quote quote, String environment) {
        var value = quote.codSelection();
        if (value == null || !value.environment().equals(environment) || !Edition.BUSINESS_COD_CASH_V1.name().equals(value.policyVersion()))
            throw new IllegalStateException("COD_QUOTE_UNAVAILABLE");
        var issued = new Policy(Edition.valueOf(value.policyVersion()), value.validFrom(), value.validUntil());
        if (!issued.applies(quote.createdAt())) throw new IllegalStateException("COD_QUOTE_UNAVAILABLE");
        return new Selection(quote.organizationId(), quote.facilityId(),
                new Reference(quote.preparationId(), quote.preparationVersion()), quote.id(),
                new Money(value.amountVnd(), value.currency()), issued);
    }

    /** Merchant input is permitted only when issuing the Quote, never when collecting. */
    static Selection atQuote(BusinessObligations.Access access, Quote quote, Policy policy,
                             long requestedVnd, Instant serverNow) {
        requireCurrent(access, quote, policy, serverNow, null);
        return new Selection(quote.organizationId(), quote.facilityId(),
                new Reference(quote.preparationId(), quote.preparationVersion()), quote.id(),
                new Money(requestedVnd, "VND"), policy);
    }

    /** Use only the server-stored selection. A changed amount requires a new Quote. */
    static Money atBooking(BusinessObligations.Access access, Quote quote, Policy policy,
                           Selection stored, Instant serverNow) {
        requireCurrent(access, quote, policy, serverNow, null);
        requireSelection(quote, policy, stored);
        return stored.amount();
    }

    /** Inside Orders' fresh Booking callback only. Does not create or authorize an obligation. */
    static void requireFreshTerms(Object resource, BusinessObligations.Access access, UUID operation,
                                  BookingView receipt, Shipment booked, Policy policy, Selection stored,
                                  Terms terms, Instant serverNow) {
        requireId(operation);
        if (resource == null || receipt == null || booked == null || terms == null)
            throw new IllegalStateException("COD_BOOKING_UNAVAILABLE");
        receipt.requireCurrent(resource);
        UUID shipment = booked.id();
        requireId(shipment);
        Quote used = booked.quote();
        requireCurrent(access, used, policy, serverNow, shipment);
        requireSelection(used, policy, stored);
        if (!operation.equals(receipt.operationKey()) || !shipment.equals(receipt.shipmentId())
                || !shipment.equals(terms.shipmentId()) || !stored.amount().equals(terms.expected())
                || !policy.edition().name().equals(terms.policyVersion())
                || !used.organizationId().equals(booked.organizationId())
                || !Objects.equals(used.facilityId(), booked.facilityId())
                || !used.creatorAccountId().equals(booked.creatorAccountId())
                || !used.preparationId().equals(booked.preparationId())
                || used.preparationVersion() != booked.preparationVersion()
                || !"CONFIRMED".equals(booked.bookingState()) || !"NOT_ACCEPTED".equals(booked.carrierState()))
            throw new IllegalStateException("COD_FRESH_BOOKING_MISMATCH");

        requireParcels(booked, terms, receipt.bindings());
        requireCurrent(access, used, policy, serverNow, shipment);
        receipt.requireCurrent(resource);
    }

    private static void requireParcels(Shipment booked, Terms terms, List<Binding> bindings) {
        // JDBC orders receipt bindings by UUID and Shipment parcels by their Booking number.
        var ids = terms.bookedParcelIds();
        if (bindings == null || bindings.size() != ids.size() || booked.parcels().size() != ids.size()
                || booked.input() == null || booked.input().parcels() == null
                || booked.input().parcels().size() != ids.size() || booked.quote().parcels().size() != ids.size())
            throw new IllegalStateException("COD_INCOMPLETE_BOOKING");
        var outstanding = new HashSet<>(bindings);
        for (int i = 0; i < ids.size(); i++) {
            var parcel = booked.parcels().get(i);
            var facts = booked.input().parcels().get(i);
            var measured = new PilotQuotes.Parcel(facts.weightGrams(), facts.lengthMm(), facts.widthMm(), facts.heightMm());
            if (parcel.parcelNumber() != i + 1 || !facts.equals(parcel.facts())
                    || !measured.equals(booked.quote().parcels().get(i))
                    || !outstanding.remove(new Binding(parcel.id(), booked.id())))
                throw new IllegalStateException("COD_PARCEL_MISMATCH");
        }
        if (!ids.equals(booked.parcels().stream().map(p -> p.id()).sorted().toList()))
            throw new IllegalStateException("COD_OBLIGATION_LOAD_MISMATCH");
    }

    private static void requireSelection(Quote quote, Policy policy, Selection stored) {
        if (stored == null || !stored.quoteId().equals(quote.id())
                || !stored.organizationId().equals(quote.organizationId())
                || !Objects.equals(stored.facilityId(), quote.facilityId())
                || !stored.preparation().equals(new Reference(quote.preparationId(), quote.preparationVersion()))
                || !stored.policy().equals(policy))
            throw new IllegalStateException("COD_REQUOTE_REQUIRED");
    }

    private static void requireScope(BusinessObligations.Access access, Quote quote) {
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
    }

    private static void requireCurrent(BusinessObligations.Access access, Quote quote, Policy policy,
                                       Instant now, UUID consumedBy) {
        requireScope(access, quote);
        if (policy == null || !policy.applies(now) || !policy.applies(quote.createdAt())
                || now.isBefore(quote.createdAt()) || quote.expiresAt() == null || !now.isBefore(quote.expiresAt())
                || !Objects.equals(quote.consumedBy(), consumedBy) || quote.route() == null
                || policy.edition() != Edition.BUSINESS_COD_CASH_V1
                || "LOCAL".equals(quote.route().classification())
                || (quote.pickupSelection() == null ? quote.route().dropOffCode() == null || quote.route().dropOffCode().isBlank()
                    : quote.route().dropOffCode() != null || !quote.pickupSelection().areaCode().equals(quote.route().originCode())))
            throw new IllegalStateException("COD_QUOTE_UNAVAILABLE");
        access.requireCurrent();
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("COD_ID_REQUIRED");
    }
}
