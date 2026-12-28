package com.elogistic.backend.pricing.internal.domain;

import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
import com.elogistic.backend.pricing.api.PilotQuotes.*;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.PickupRate;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import static com.elogistic.backend.pricing.api.PilotQuoteFailure.Code.*;

/** Shared by Personal and Business. A missing or overlapping rate never implies zero. */
public final class PickupPricing {
    private final String environment;
    private final List<PickupRate> rates;

    public PickupPricing(String environment, List<PickupRate> rates) {
        if (environment == null || environment.isBlank()) throw new IllegalArgumentException("PICKUP_ENVIRONMENT");
        this.environment = environment;
        this.rates = List.copyOf(rates);
    }

    public static PickupPricing disabled() { return new PickupPricing("DISABLED", List.of()); }

    public static void requireMethod(Route route, PickupSelection.Choice choice) {
        if (route == null || (route.dropOffCode() == null) != (choice != null)
                || route.dropOffCode() != null && route.dropOffCode().isBlank())
            throw new PilotQuoteFailure(UNSUPPORTED_ROUTE);
    }

    public PickupSelection issue(PickupSelection.Access access, Route route, PickupSelection.Choice choice, Rules rules, Instant now) {
        requireMethod(route, choice);
        if (choice == null) return null;
        if (rates.isEmpty() || access == null)
            throw new PilotQuoteFailure(PILOT_DISABLED);
        var offer = access.requirePickup(route, choice);
        if (offer == null || !choice.equals(offer.choice()) || !now.isBefore(offer.start()))
            throw new PilotQuoteFailure(PRECONDITION_STALE);
        var rate = resolve(offer.serviceCode(), rules, now);
        var fee = rate.issue(offer.serviceCode(), rules, now);
        return PickupSelection.issue(offer, environment, route.originCode(), fee.policyVersion(), fee.amountVnd());
    }

    private PickupRate resolve(String service, Rules rules, Instant instant) {
        var matches = rates.stream().filter(rate -> rate.serviceCode().equals(service)
                && rate.tariffVersion().equals(rules.version()) && !instant.isBefore(rate.effectiveFrom())
                && (rate.effectiveTo() == null || instant.isBefore(rate.effectiveTo()))).toList();
        if (matches.size() != 1) throw new PilotQuoteFailure(PILOT_DISABLED);
        return matches.getFirst();
    }

    public boolean valid(PickupSelection.Access access, Route route, PickupSelection recorded, Rules rules, Instant now,
                         Instant created, Instant expires, List<Parcel> parcels, List<Line> lines,
                         long total, String tax) {
        if (recorded == null) return route.dropOffCode() != null
                && QuoteSnapshotPolicy.valid(rules, route.classification(), created, expires, parcels, lines, total, tax);
        if (route.dropOffCode() != null || !environment.equals(recorded.environment())
                || !Objects.equals(route.originCode(), recorded.areaCode())) return false;
        var historical = resolve(recorded.serviceCode(), rules, created);
        var fee = new QuoteSnapshotPolicy.PickupFee(recorded.policyVersion(), recorded.surchargeVnd());
        return QuoteSnapshotPolicy.validPickup(rules, route.classification(), created, expires, parcels, lines,
                total, tax, recorded.serviceCode(), historical, fee)
                && recorded.equals(issue(access, route, recorded.choice(), rules, now));
    }
}
