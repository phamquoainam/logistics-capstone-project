package com.elogistic.backend.pricing.internal.domain;

import com.elogistic.backend.pricing.api.PilotQuotes.*;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.PickupFee;
import com.elogistic.backend.pricing.internal.domain.QuoteSnapshotPolicy.PickupRate;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PickupQuoteSnapshotTests {
    private final Rules issued = new Rules("T1", 25000, 3000, 38000, 5000, 500, 5000,
            5, 20000, 1000, 2000, 900, "SIMULATION_NOT_TAX_INVOICE");
    private final Instant start = Instant.parse("2026-12-16T00:00:00Z");
    private final List<Parcel> parcels = List.of(new Parcel(501, 100, 100, 100), new Parcel(500, 100, 100, 100));
    private final List<Line> lines = RoadTariffCalculation.calculate(issued, "INTRA", parcels);
    private final PickupFee free = new PickupFee("V1", 0);
    private final PickupRate rate = new PickupRate("ROAD_STANDARD", "T1", free, start, start.plusSeconds(60));

    private boolean valid(PickupRate policy, PickupFee fee, long total) {
        return QuoteSnapshotPolicy.validPickup(issued, "INTRA", start, start.plusSeconds(900),
                parcels, lines, total, issued.taxTreatment(), "ROAD_STANDARD", policy, fee);
    }

    @Test void explicitZeroUsesTheOriginalTransportTariff() {
        assertEquals(53000L, rate.issue("ROAD_STANDARD", issued, start).totalWithShipping(53000));
        assertTrue(valid(rate, free, 53000));
        assertFalse(valid(rate, free, 52999));
        assertFalse(QuoteSnapshotPolicy.validPickup(issued, "INTRA", start, start.plusSeconds(900),
                parcels, List.of(lines.getFirst()), 53000, issued.taxTreatment(), "ROAD_STANDARD", rate, free));
    }

    @Test void missingPolicyOrAmountNeverMeansFree() {
        assertFalse(valid(null, free, 53000));
        assertFalse(valid(rate, null, 53000));
        assertThrows(IllegalArgumentException.class, () -> new PickupFee("", 0));
        assertThrows(IllegalArgumentException.class, () -> new PickupFee("V1", -1));
    }

    @Test void cannotReplaceTheIssuedVersionEvenAtTheSamePrice() {
        var newer = new PickupRate("ROAD_STANDARD", "T1", new PickupFee("V2", 0), start, null);
        assertFalse(valid(newer, free, 53000));
        assertFalse(valid(rate, newer.fee(), 53000));
        assertFalse(valid(rate, new PickupFee("V1", 1), 53001));
    }

    @Test void issuanceBindsServiceTariffAndHalfOpenInterval() {
        assertThrows(IllegalArgumentException.class, () -> rate.issue("OTHER", issued, start));
        assertThrows(IllegalArgumentException.class, () -> rate.issue("ROAD_STANDARD", issued, start.minusNanos(1)));
        assertThrows(IllegalArgumentException.class, () -> rate.issue("ROAD_STANDARD", issued, rate.effectiveTo()));
        assertFalse(valid(new PickupRate("ROAD_STANDARD", "T2", free, start, null), free, 53000));
        assertThrows(IllegalArgumentException.class, () -> new PickupRate("ROAD_STANDARD", "T1", free, start, start));
    }

    @Test void hypotheticalRateIsAddedOnceAndCannotOverflow() {
        // Arithmetic fixture only. No paid Pickup policy is installed.
        var fee = new PickupFee("arithmetic", 1000);
        var other = new PickupRate("ROAD_STANDARD", "T1", fee, start, null);
        assertTrue(valid(other, fee, fee.totalWithShipping(53000)));
        assertFalse(valid(other, fee, 55000));
        assertThrows(ArithmeticException.class, () -> fee.totalWithShipping(Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> fee.totalWithShipping(0));
    }
}
