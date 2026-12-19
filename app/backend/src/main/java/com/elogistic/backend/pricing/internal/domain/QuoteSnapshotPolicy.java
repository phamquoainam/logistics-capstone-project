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

    /** A server-issued Pickup fee, captured once per Quote, never per parcel. */
    public record PickupFee(String policyVersion, long amountVnd) {
        public PickupFee {
            if (policyVersion == null || policyVersion.isBlank() || amountVnd < 0)
                throw new IllegalArgumentException("PICKUP_FEE_INVALID");
        }

        public long totalWithShipping(long shippingVnd) {
            if (shippingVnd < 1) throw new IllegalArgumentException("SHIPPING_AMOUNT_INVALID");
            return Math.addExact(shippingVnd, amountVnd);
        }
    }

    /** Resolved by Pricing from the applicable service and version, never supplied by a customer. */
    public record PickupRate(String serviceCode, String tariffVersion, PickupFee fee,
                             Instant effectiveFrom, Instant effectiveTo) {
        public PickupRate {
            if (serviceCode == null || serviceCode.isBlank() || tariffVersion == null || tariffVersion.isBlank()
                    || fee == null || effectiveFrom == null || effectiveTo != null && !effectiveFrom.isBefore(effectiveTo))
                throw new IllegalArgumentException("PICKUP_RATE_INVALID");
        }

        public PickupFee issue(String service, Rules tariff, Instant at) {
            if (!serviceCode.equals(service) || tariff == null || !tariffVersion.equals(tariff.version())
                    || at == null || at.isBefore(effectiveFrom) || effectiveTo != null && !at.isBefore(effectiveTo))
                throw new IllegalArgumentException("PICKUP_RATE_UNAVAILABLE");
            return fee;
        }
    }

    /** Validate against the historical rate, including a zero fee. Absence is never a free Pickup. */
    public static boolean validPickup(Rules issued, String classification, Instant created, Instant expires,
                                      List<Parcel> parcels, List<Line> lines, long total, String tax,
                                      String service, PickupRate historical, PickupFee recorded) {
        if (historical == null || recorded == null || total <= recorded.amountVnd()) return false;
        try {
            return historical.issue(service, issued, created).equals(recorded)
                && valid(issued, classification, created, expires, parcels, lines, total - recorded.amountVnd(), tax);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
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
