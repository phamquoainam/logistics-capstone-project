package com.elogistic.backend.pricing.internal.domain;

import com.elogistic.backend.pricing.api.PilotQuotes.*;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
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

    private final PickupSelection.Choice slot =
            new PickupSelection.Choice(java.util.UUID.randomUUID(), 1);
    private final PickupSelection.Offer offer =
            new PickupSelection.Offer(slot,"ROAD_STANDARD",java.time.ZoneOffset.UTC,
                    start.plusSeconds(30),start.plusSeconds(120),java.util.UUID.randomUUID(),2,java.util.UUID.randomUUID(),3);
    private final Route route = new Route("V1","A","B","INTRA",null);
    private final PickupSelection.Access access = new PickupSelection.Access() {
        @Override public PickupSelection.Offer requirePickup(Route requested, PickupSelection.Choice choice) {
            assertEquals(route,requested);
            assertEquals(slot,choice);
            return offer;
        }
    };

    @Test void currentCoverageAndHistoricalFeeMustBothMatchForConsumption() {
        var policy = new PickupPricing("TEST",List.of(rate));
        var issuedSelection = policy.issue(access,route,slot,issued,start);
        assertEquals(0L,issuedSelection.surchargeVnd());
        assertThrows(PilotQuoteFailure.class, () -> policy.issue(access,route,slot,issued,offer.start()));
        assertThrows(PilotQuoteFailure.class, () -> policy.valid(access,route,issuedSelection,issued,offer.start(),
                start,start.plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        assertTrue(policy.valid(access,route,issuedSelection,issued,start.plusSeconds(1),
                start,start.plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        var different = new PickupPricing("LOCAL",List.of(rate));
        assertFalse(different.valid(access,route,issuedSelection,issued,start.plusSeconds(1),
                start,start.plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        assertThrows(PilotQuoteFailure.class, () -> policy.valid(new PickupSelection.Access(){},route,
                issuedSelection,issued,start,start,start.plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        assertThrows(PilotQuoteFailure.class, () -> policy.issue(access,route,slot,issued,start.plusSeconds(60)));
    }

    @Test void continuousTestPickupCanIssueAndConsumeUntilSlotEndWithoutExtendingTheRate() {
        var extended = new PickupRate("ROAD_STANDARD", "T1", free, start, null);
        var policy = new PickupPricing("TEST",List.of(extended),false,true);
        var selection = policy.issue(access,route,slot,issued,offer.start());
        assertTrue(policy.valid(access,route,selection,issued,offer.end().minusNanos(1),
                offer.start(),offer.start().plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        assertThrows(PilotQuoteFailure.class, () -> policy.valid(access,route,selection,issued,offer.end(),
                offer.start(),offer.start().plusSeconds(900),parcels,lines,53000,issued.taxTreatment()));
        assertThrows(PilotQuoteFailure.class, () -> new PickupPricing("TEST",List.of(rate),false,true)
                .issue(access,route,slot,issued,rate.effectiveTo()));
        assertThrows(IllegalArgumentException.class, () -> new PickupPricing("LOCAL",List.of(extended),false,true));
    }

    @Test void onlyTestRoadPolicyFollowsPublicationForSameServiceAndWindow() {
        var suffix = "1A2B3C4D-1111-2222-3333-444455556666";
        var standard = new Rules("ARGO-ROAD-STANDARD-"+suffix,27000,3500,39000,5100,500,5000,
                5,20000,1000,2000,900,issued.taxTreatment(),new LocalRate(17500,2100));
        var eco = new Rules("ARGO-ROAD-ECO-"+suffix,22000,3000,33000,4100,500,5000,
                5,20000,1000,2000,900,issued.taxTreatment(),new LocalRate(14000,1600));
        var policy = new PickupPricing("TEST",List.of(rate),true);
        var selection = policy.issue(access,route,slot,standard,start);
        assertEquals(0,selection.surchargeVnd());
        assertTrue(policy.valid(access,route,selection,standard,start.plusSeconds(1),start,start.plusSeconds(900),
                parcels,RoadTariffCalculation.calculate(standard,"INTRA",parcels),57500,issued.taxTreatment()));
        assertThrows(PilotQuoteFailure.class,()->policy.issue(access,route,slot,eco,start));
        assertThrows(PilotQuoteFailure.class,()->new PickupPricing("TEST",List.of(rate)).issue(access,route,slot,standard,start));
        assertThrows(IllegalArgumentException.class,()->new PickupPricing("LOCAL",List.of(rate),true));
    }
    @Test void missingAmbiguousAndMismatchedPickupNeverFallBackToDropOff() {
        var off = PickupPricing.disabled();
        assertThrows(PilotQuoteFailure.class, () -> off.issue(access,route,slot,issued,start));
        assertThrows(PilotQuoteFailure.class, () -> off.issue(access,route,null,issued,start));
        var drop = new Route("V1","A","B","INTRA","DROP");
        assertThrows(PilotQuoteFailure.class, () -> off.issue(access,drop,slot,issued,start));
        assertNull(off.issue(null,drop,null,issued,start));
        assertThrows(PilotQuoteFailure.class, () ->
                new PickupPricing("TEST",List.of(rate,rate)).issue(access,route,slot,issued,start));
        var changed = new PickupSelection.Access() {
            @Override public PickupSelection.Offer requirePickup(Route r, PickupSelection.Choice choice) {
                return new PickupSelection.Offer(new PickupSelection.Choice(slot.slotId(),2),offer.serviceCode(),
                        offer.zone(),offer.start(),offer.end(),offer.stationId(),2,offer.coverageId(),3);
            }
        };
        assertThrows(PilotQuoteFailure.class, () -> new PickupPricing("TEST",List.of(rate))
                .issue(changed,route,slot,issued,start));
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
