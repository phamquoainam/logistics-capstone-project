package com.elogistic.backend.pricing.api;

import java.time.Instant;
import java.util.List;

/** Public simulation tariff only. No Quote ID, owner, Merchant contract or consumption capability. */
public interface PublicPilotEstimates {
    record Estimate(String kind, String serviceCode, String tariffVersion,
                    List<PilotQuotes.Line> feeLines, long totalVnd, String currency,
                    String taxTreatment, Instant serverTime, Instant expiresAt, boolean bookingAllowed) {
        public Estimate { feeLines = List.copyOf(feeLines); }
    }
    PilotQuotes.Rules rules();
    /** Owner read at the server-captured instant; default unavailable for adapters without this capability. */
    default PilotQuotes.Rules rules(Instant capturedAt){throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);}
    /** Only published rates, never comparison-only amounts, for a public network decision. */
    default PilotQuotes.Rules publishedRules(RoadService service, Instant capturedAt) {
        if (service != RoadService.ROAD_STANDARD) throw new PilotQuoteFailure(PilotQuoteFailure.Code.PILOT_DISABLED);
        return rules(capturedAt);
    }
    List<String> comparisonServices(PilotQuotes.Rules current);
    Estimate estimate(String serviceCode, String classification, List<PilotQuotes.Parcel> parcels);
}
