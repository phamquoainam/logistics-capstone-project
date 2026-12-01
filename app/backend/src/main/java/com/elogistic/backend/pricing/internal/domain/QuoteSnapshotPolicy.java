package com.elogistic.backend.pricing.internal.domain;

import com.elogistic.backend.pricing.api.PilotQuotes.*;
import java.time.Instant;
import java.util.List;

/** Validate the issued version, never reprice an existing Quote using today's tariff. */
public final class QuoteSnapshotPolicy {
    private QuoteSnapshotPolicy() {}

    public static boolean valid(Rules issued, String classification, Instant created, Instant expires,
                                List<Parcel> parcels, List<Line> lines, long total, String tax) {
        return issued != null && created != null && expires != null && total > 0
            && issued.taxTreatment().equals(tax)
            && created.plusSeconds(issued.ttlSeconds()).equals(expires)
            && matches(issued, classification, parcels, lines, total);
    }

    private static boolean matches(Rules rules, String classification, List<Parcel> parcels,
                                   List<Line> lines, long total) {
        try {
            var calculated = RoadTariffCalculation.calculate(rules, classification, parcels);
            long sum = 0;
            for (var line : calculated) sum = Math.addExact(sum, line.feeVnd());
            return calculated.equals(lines) && sum == total;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return false;
        }
    }
}
