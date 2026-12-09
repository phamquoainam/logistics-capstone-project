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
    public PilotEstimateApplication(PilotQuoteStore store, Clock clock, boolean enabled) {
        this.store = store; this.clock = clock; this.enabled = enabled;
    }
    @Override public PilotQuotes.Rules rules() {
        if (!enabled) throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return store.rules(clock.instant());
    }
    @Override public PilotQuotes.Rules rules(java.time.Instant capturedAt) {
        if(!enabled||capturedAt==null||capturedAt.isAfter(clock.instant()))throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return store.rules(capturedAt);
    }
    @Override public Estimate estimate(String classification, List<PilotQuotes.Parcel> parcels) {
        var issued = rules();
        try {
            var lines = RoadTariffCalculation.calculate(issued, classification, parcels);
            long total = 0;
            for (var line : lines) total = Math.addExact(total, line.feeVnd());
            var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            return new Estimate("PUBLIC_ESTIMATE", "ROAD_STANDARD", issued.version(), lines,
                total, "VND", issued.taxTreatment(), now, now.plusSeconds(issued.ttlSeconds()), false);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new PilotQuoteFailure(PilotQuoteFailure.Code.PARCEL_NOT_ELIGIBLE);
        }
    }
}
