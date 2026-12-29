package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.*;
import com.elogistic.backend.pricing.internal.application.port.PilotQuoteStore;
import com.elogistic.backend.pricing.internal.domain.RoadTariffCalculation;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Uses the existing integer engine and public tariff reader; never issues/persists a Quote. */
public final class PilotEstimateApplication implements PublicPilotEstimates {
    private final PilotQuoteStore store;
    private final Clock clock;
    private final boolean enabled;
    private final List<Rate> comparisons;
    private final boolean publishedCards;
    public record Rate(String service, String version, long intraFirst, long intraStep, long interFirst, long interStep) {
        PilotQuotes.Rules apply(PilotQuotes.Rules base) {
            return new PilotQuotes.Rules(version, intraFirst, intraStep, interFirst, interStep,
                base.stepGrams(), base.volumetricDivisor(), base.maxParcels(), base.maxActualGrams(),
                base.maxDimensionMm(), base.maxGirthMm(), base.ttlSeconds(), base.taxTreatment());
        }
    }
    public PilotEstimateApplication(PilotQuoteStore store, Clock clock, boolean enabled) {
        this(store, clock, enabled, List.of());
    }
    public PilotEstimateApplication(PilotQuoteStore store, Clock clock, boolean enabled, List<Rate> comparisons) {
        this(store,clock,enabled,comparisons,false);
    }
    public PilotEstimateApplication(PilotQuoteStore store,Clock clock,boolean enabled,List<Rate> comparisons,
                                    boolean publishedCards) {
        this.store = store; this.clock = clock; this.enabled = enabled;
        this.publishedCards=publishedCards;
        this.comparisons = List.copyOf(comparisons);
    }
    @Override public PilotQuotes.Rules rules() {
        if (!enabled) throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return store.rules(clock.instant());
    }
    @Override public PilotQuotes.Rules rules(java.time.Instant capturedAt) {
        if(!enabled||capturedAt==null||capturedAt.isAfter(clock.instant()))throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return store.rules(capturedAt);
    }
    @Override public PilotQuotes.Rules publishedRules(RoadService service, java.time.Instant capturedAt) {
        var standard = rules(capturedAt);
        if (service == RoadService.ROAD_STANDARD) return standard;
        if (!publishedCards || !supportsComparison(standard)
                || comparisons.stream().noneMatch(rate -> rate.service().equals(service.name())))
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return store.dropOffOffers(capturedAt).get(service);
    }
    private boolean supportsComparison(PilotQuotes.Rules current) {
        return enabled && !comparisons.isEmpty() && current.stepGrams()==500 && current.volumetricDivisor()==5000
                && (publishedCards || "ARGO-ROAD-TARIFF-1".equals(current.version()));
    }
    @Override public List<String> comparisonServices(PilotQuotes.Rules current) {
        if (!supportsComparison(current)) return List.of();
        var allowed = comparisons.stream().map(Rate::service);
        if (!publishedCards) return allowed.toList();
        var cards = store.dropOffOffers(clock.instant());
        return allowed.filter(code -> cards.containsKey(RoadService.valueOf(code))).toList();
    }
    @Override public Estimate estimate(String serviceCode, String classification, List<PilotQuotes.Parcel> parcels) {
        if (!enabled) throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var issued = store.rules(now);
        if (!"ROAD_STANDARD".equals(serviceCode)) {
            if (!supportsComparison(issued)) throw new PilotQuoteFailure(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE);
            var rate = comparisons.stream().filter(r -> r.service().equals(serviceCode)).findFirst()
                .orElseThrow(() -> new PilotQuoteFailure(PilotQuoteFailure.Code.VALIDATION_FAILED));
            issued = publishedCards ? store.dropOffOffers(now).get(RoadService.valueOf(serviceCode)) : rate.apply(issued);
        }
        if (issued==null || "LOCAL".equals(classification) && (!publishedCards || issued.local()==null))
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.UNSUPPORTED_ROUTE);
        try {
            var lines = RoadTariffCalculation.calculate(issued, classification, parcels);
            long total = 0;
            for (var line : lines) total = Math.addExact(total, line.feeVnd());
            return new Estimate("PUBLIC_ESTIMATE", serviceCode, issued.version(), lines,
                total, "VND", issued.taxTreatment(), now, now.plusSeconds(issued.ttlSeconds()), false);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.PARCEL_NOT_ELIGIBLE);
        }
    }
}
