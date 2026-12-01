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
    Estimate estimate(String classification, List<PilotQuotes.Parcel> parcels);
}
