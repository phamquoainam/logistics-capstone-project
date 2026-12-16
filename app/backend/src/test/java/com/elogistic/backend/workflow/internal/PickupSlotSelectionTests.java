package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.*;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.PickupRequestChanges.History;
import com.elogistic.backend.workflow.internal.PickupRequestChanges.Observation;
import com.elogistic.backend.workflow.internal.PickupSlotSelection.Offer;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.workflow.internal.PickupRequestChanges.beforeAssignment;
import static com.elogistic.backend.workflow.internal.PickupRequestChanges.reschedule;
import static com.elogistic.backend.workflow.internal.PickupSlotSelection.select;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupSlotSelectionTests {
    private final BookedService route = new BookedService("V1", "ROAD", "A", "B");
    private final Instant now = Instant.parse("2026-12-14T00:00:00Z");
    private final Slot slot = new Slot(ref(), now.plusSeconds(3600), now.plusSeconds(7200),
            ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Ref coverage = ref(), station = ref();
    private final PublishedService published = publication(now, slot.end());
    private final SiteDetail open = site(station, "A", "08:00-09:00");
    private final Offer offer = offer(List.of(open), 1);

    private static Ref ref() { return new Ref(randomUUID(), 2); }
    private PublishedService publication(Instant from, Instant until) {
        return new PublishedService(route, new Validity(coverage.id(), coverage.version(), from, until));
    }
    private SiteDetail site(Ref ref, String area, String hours) {
        return new SiteDetail(ref.id(), "TEST", "Station", "STATION", "ACTIVE", ref.version(), null,
                area, null, null, slot.zone().getId(), Map.of("MON", List.of(hours)), List.of("SITE_READ"),
                now, slot.end(), "SIMULATION", List.of());
    }
    private Offer offer(List<SiteDetail> sites, int total) {
        return new Offer("V1", "A", "ROAD", slot, now, null, total, sites);
    }

    @Test void choosesOnlyStationCoveringTheWholeSlot() {
        var partial = site(ref(), "A", "08:00-08:59");
        var decision = select(route, published, slot, offer(List.of(partial, open), 2), now).orElseThrow();
        assertEquals(station, decision.station());
        assertEquals(coverage, decision.coverage());
        assertEquals(slot, decision.slot());
        assertTrue(select(route, published, slot, offer(List.of(partial), 1), now).isEmpty());
    }

    @Test void refusesAmbiguousDuplicateOrIncompleteStationSets() {
        var other = site(ref(), "A", "07:00-18:00");
        for (var bad : List.of(offer(List.of(open, other), 2), offer(List.of(other, open), 2),
                offer(List.of(open, open), 2), offer(List.of(open), 2), offer(List.of(), 0),
                offer(List.of(site(ref(), "B", "08:00-09:00")), 1)))
            assertTrue(select(route, published, slot, bad, now).isEmpty());
    }

    @Test void requiresExactAreaServiceDatasetAndPublishedRoute() {
        for (var wrong : List.of(new BookedService("V2", "ROAD", "A", "B"),
                new BookedService("V1", "OTHER", "A", "B"), new BookedService("V1", "ROAD", "Z", "B")))
            assertTrue(select(wrong, new PublishedService(wrong, published.validity()), slot, offer, now).isEmpty());
        assertTrue(select(new BookedService("V1", "ROAD", "A", "C"), published, slot, offer, now).isEmpty());
    }

    @Test void deniesMissingFutureOrExpiringCoverageAndInactiveOffer() {
        assertTrue(select(route, null, slot, offer, now).isEmpty());
        assertTrue(select(route, new PublishedService(route, null), slot, offer, now).isEmpty());
        for (var invalid : List.of(publication(now.plusSeconds(1), null), publication(now, slot.end().minusNanos(1))))
            assertTrue(select(route, invalid, slot, offer, now).isEmpty());
        var expired = new Offer("V1", "A", "ROAD", slot, now.minusSeconds(20), now, 1, List.of(open));
        assertTrue(select(route, published, slot, expired, now).isEmpty());
    }

    @Test void staleSlotOrChangedTimezoneCannotReuseTheDecision() {
        var stale = new Slot(new Ref(slot.ref().id(), 1), slot.start(), slot.end(), slot.zone());
        var wrongZone = new Slot(slot.ref(), slot.start(), slot.end(), ZoneId.of("UTC"));
        for (var other : List.of(stale, wrongZone))
            assertTrue(select(route, published, other, offer, now).isEmpty());
        assertTrue(select(route, published, slot, offer, slot.end()).isEmpty());
    }

    @Test void recheckRequiresExactCoverageAndStationVersionsFromOrders() {
        var decision = select(route, published, slot, offer, now).orElseThrow();
        var booking = new Booking(ref(), randomUUID(), randomUUID());
        var parcels = List.of(new Binding(randomUUID(), booking.shipmentId()));
        var request = ref();
        assertTrue(decision.matches(new Snapshot(request, booking, coverage, station, slot, parcels)));
        var oldSite = new Ref(station.id(), station.version() - 1);
        var oldCoverage = new Ref(coverage.id(), coverage.version() - 1);
        assertFalse(decision.matches(new Snapshot(request, booking, coverage, oldSite, slot, parcels)));
        assertFalse(decision.matches(new Snapshot(request, booking, oldCoverage, station, slot, parcels)));
    }

    private Snapshot scheduled(Ref request) {
        var booking = new Booking(ref(), randomUUID(), randomUUID());
        var previous = new Slot(ref(), now, now.plusSeconds(1200), slot.zone());
        return new Snapshot(request, booking, coverage, station, previous,
                List.of(new Binding(randomUUID(), booking.shipmentId())));
    }

    private static Current confirmed(Snapshot s) {
        return new Current(s, s.booking(), s.parcels());
    }

    @Test void senderChangesRequireVerifiedAbsenceForThisRequestRevision() {
        var request = ref();
        var s = scheduled(request);
        var current = confirmed(s);
        var free = new Observation(s, History.NEVER_ASSIGNED);
        assertTrue(beforeAssignment(request, current, free));
        assertFalse(beforeAssignment(ref(), current, free));
        assertFalse(beforeAssignment(new Ref(request.id(), 1), current, free));
        assertFalse(beforeAssignment(request, current, null));
        assertFalse(beforeAssignment(request, current, new Observation(null, History.NEVER_ASSIGNED)));
        assertFalse(beforeAssignment(request, current, new Observation(s, null)));
        assertFalse(beforeAssignment(request, current, new Observation(scheduled(request), History.NEVER_ASSIGNED)));
        assertFalse(beforeAssignment(request, new Cancelled(request), free));
        assertFalse(beforeAssignment(request, null, free));
        for (var state : Unavailable.values()) assertFalse(beforeAssignment(request, state, free));
    }

    @Test void assignmentOrLostSourceBlocksBothSenderActionsOnRecheck() {
        var s = scheduled(ref());
        var current = confirmed(s);
        assertTrue(reschedule(s.request(), current, new Observation(s, History.NEVER_ASSIGNED),
                route, published, slot, offer, now).isPresent());
        for (var status : List.of(History.ASSIGNED, History.UNAVAILABLE)) {
            var changed = new Observation(s, status);
            assertFalse(beforeAssignment(s.request(), current, changed));
            assertTrue(reschedule(s.request(), current, changed, route, published, slot, offer, now).isEmpty());
        }
    }

    @Test void rescheduleRechecksStationServiceCoverageAndTimeWithoutEditingTheBooking() {
        var s = scheduled(ref());
        var current = confirmed(s);
        var free = new Observation(s, History.NEVER_ASSIGNED);
        var elsewhere = offer(List.of(site(ref(), "A", "08:00-09:00")), 1);
        assertTrue(reschedule(s.request(), current, free, route, published, slot, elsewhere, now).isEmpty());
        assertTrue(reschedule(s.request(), current, free, route, null, slot, offer, now).isEmpty());
        assertTrue(reschedule(s.request(), current, free, route, published, slot, offer, slot.end()).isEmpty());
        var different = new BookedService("V1", "OTHER", "A", "B");
        assertTrue(reschedule(s.request(), current, free, different, published, slot, offer, now).isEmpty());
        var next = reschedule(s.request(), current, free, route, published, slot, offer, now).orElseThrow();
        assertEquals(station, next.station());
        assertEquals(slot, next.slot());
        assertNotEquals(next.slot(), current.snapshot().slot());
        assertEquals(s, current.snapshot());
    }

    @Test void reschedulingCannotRewriteOrDowngradeTheOriginalSlotRevision() {
        var s = scheduled(ref());
        for (long version : List.of(1L, 2L, 3L)) {
            var replacement = new Slot(new Ref(s.slot().ref().id(), version), slot.start(), slot.end(), slot.zone());
            var changed = new Offer("V1", "A", "ROAD", replacement, now, null, 1, List.of(open));
            assertEquals(version == 3, reschedule(s.request(), confirmed(s), new Observation(s, History.NEVER_ASSIGNED),
                    route, published, replacement, changed, now).isPresent());
        }
    }
}
