package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SitePage;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.*;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.History;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Observation;
import com.elogistic.backend.workflow.internal.PickupSlotSelection.Offer;
import com.elogistic.backend.pricing.api.PilotQuotes;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.workflow.internal.PickupRequestChanges.beforeAssignment;
import static com.elogistic.backend.workflow.internal.PickupRequestChanges.cancellationRevision;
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

    private final Object physical = new Object();
    private PickupOffer config(Ref target) {
        return new PickupOffer(published, new PickupSlot(slot.ref().id(), slot.ref().version(), target.id(),
                target.version(), slot.zone().getId(), slot.start(), slot.end(), now, null, 1), now);
    }

    private CarrierNetworkReads sites(SitePage... pages) {
        return new CarrierNetworkReads() {
            public SiteDetail site(Access a, UUID id) { return fail("Single site is not proof of uniqueness"); }
            public SitePage sites(Access a, SiteQuery q) {
                assertEquals("ACTIVE",q.state());
                assertEquals("STATION",q.type());
                assertEquals(route.originAreaCode(),q.areaCode());
                assertEquals(100,q.size());
                return pages[q.page()];
            }
        };
    }

    @Test void pricingUsesTheLockedServerSlotAndRequiresVacancy() {
        var network = sites(new SitePage(List.of(open),1,0,100));
        var choice = new PickupSelection.Choice(slot.ref().id(), slot.ref().version());
        var selected = new PilotQuotes.Route("V1","A","B","INTRA",null);
        class Capacity implements FreshPickupBookings {
            boolean full;
            int calls;
            @Override public void requireVacancy(Object r, Ref requested, SlotAccess access) {
                assertSame(physical,r);
                assertEquals(slot.ref(),requested);
                access.requireCurrent(r, requested);
                assertThrows(IllegalStateException.class, () -> access.requireCurrent(new Object(),requested));
                assertThrows(IllegalStateException.class, () -> access.requireCurrent(r,ref()));
                calls++;
                if (full) throw new IllegalStateException("FULL");
            }
            @Override public void initialize(Object r, UUID key, Snapshot expected, Admission admission,
                                              java.util.function.Consumer<Current> callback) {
                fail("A quote cannot book a slot");
            }
        }
        var capacity = new Capacity();
        var quote = PickupSlotSelection.forPricing(physical, r -> config(station),route,selected,choice,
                network,() -> {},capacity,false);
        assertEquals(slot.start(),quote.start());
        assertEquals(slot.end(),quote.end());
        assertEquals(slot.zone(),quote.zone());
        assertEquals(station.id(),quote.stationId());
        assertEquals(coverage.id(),quote.coverageId());
        assertEquals(1,capacity.calls);
        capacity.full = true;
        assertThrows(IllegalStateException.class, () -> PickupSlotSelection.forPricing(physical,
                r -> config(station),route,selected,choice,network,() -> {},capacity,false));
        assertEquals(2,capacity.calls);
        for (var wrong : List.of(new PilotQuotes.Route("V1","A","C","INTRA",null),
                new PilotQuotes.Route("V1","A","B","INTRA","DROP")))
            assertThrows(IllegalStateException.class, () -> PickupSlotSelection.forPricing(physical,
                    r -> fail("Foreign route"),route,wrong,choice,network,() -> {},capacity,false));
        assertEquals(2,capacity.calls);
    }

    @Test void lockedOfferBindsFullStationSetAndSlotRevision() {
        var network = sites(new SitePage(List.of(open),1,0,100));
        var decision = PickupSlotSelection.current(physical, r -> {
            assertSame(physical, r);
            return config(station);
        }, route, slot, network, () -> {});
        assertEquals(station, decision.station());
        assertEquals(coverage, decision.coverage());
        for (var target : List.of(ref(), new Ref(station.id(), station.version()+1)))
            assertThrows(IllegalStateException.class, () -> PickupSlotSelection.current(
                    physical, r -> config(target), route, slot, network, () -> {}));
        var other = new Slot(ref(),slot.start(),slot.end(),slot.zone());
        assertThrows(IllegalStateException.class, () -> PickupSlotSelection.current(
                physical,r -> config(station),route,other,network,() -> {}));
    }

    @Test void lockedOfferDeniesTruncatedChangedOrAmbiguousPages() {
        var first = java.util.stream.IntStream.range(0,100)
                .mapToObj(i -> site(ref(),"A","07:00-07:59")).toList();
        var start = new SitePage(first,101,0,100);
        var end = new SitePage(List.of(open),101,1,100);
        assertEquals(station, PickupSlotSelection.current(physical, r -> config(station), route,
                slot, sites(start,end), () -> {}).station());
        for (var network : List.of(sites(new SitePage(List.of(open),2,0,100)),
                sites(start,new SitePage(List.of(open),102,1,100)),
                sites(start,new SitePage(List.of(open),101,0,100)),
                sites(new SitePage(List.of(open,site(ref(),"A","08:00-09:00")),2,0,100))))
            assertThrows(IllegalStateException.class, () -> PickupSlotSelection.current(
                    physical,r -> config(station),route,slot,network,() -> {}));
    }

    @Test void lockedOfferRechecksPublicationTimeAndAccessAfterPagination() {
        var network = sites(new SitePage(List.of(open),1,0,100));
        for (var changed : List.of(config(ref()), new PickupOffer(published,config(station).slot(),slot.end()),
                new PickupOffer(publication(now,null),config(station).slot(),now))) {
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            assertThrows(IllegalStateException.class, () -> PickupSlotSelection.current(physical,
                    r -> reads.incrementAndGet() == 1 ? config(station) : changed, route,slot,network,() -> {}));
        }
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(SecurityException.class, () -> PickupSlotSelection.current(physical,r -> config(station),
                route,slot,network,() -> { if (checks.incrementAndGet() > 1) throw new SecurityException(); }));
    }

    @Test void rejectsSlotZoneDifferentFromTheStationZone() {
        var wrong = new Slot(slot.ref(),slot.start(),slot.end(),ZoneId.of("UTC"));
        var bad = new Offer("V1","A","ROAD",wrong,now,null,1,List.of(open));
        assertTrue(select(route,published,wrong,bad,now).isEmpty());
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

    @Test void newSalesCloseAtStartWhileExistingPickupCanStillRun() {
        assertTrue(select(route,published,slot,offer,slot.start().minusNanos(1)).isPresent());
        assertTrue(select(route,published,slot,offer,slot.start()).isEmpty());
        assertTrue(select(route,published,slot,offer,slot.end().minusNanos(1)).isEmpty());
        assertTrue(PickupSlotSelection.serviceWindow(route,published,slot,offer,slot.start()).isPresent());
        assertTrue(PickupSlotSelection.serviceWindow(route,published,slot,offer,slot.end().minusNanos(1)).isPresent());
        assertTrue(PickupSlotSelection.serviceWindow(route,published,slot,offer,slot.end()).isEmpty());
    }

    @Test void continuousCalendarIncludesAnOngoingWindowUntilLocalMidnightOnly() {
        var midnight = now.plusSeconds(17 * 3600);
        var late = new Slot(ref(), midnight.minusSeconds(3600), midnight, slot.zone());
        var site = new SiteDetail(station.id(), "ST", "Station", "STATION", "ACTIVE", station.version(), null,
                "A", null, null, late.zone().getId(), Map.of("MON", List.of("08:00-18:00")), List.of("SITE_READ"),
                now, null, "SIMULATION", List.of());
        var network = sites(new SitePage(List.of(site),1,0,100));
        var publication = publication(now,null);
        var source = new PickupSlot(late.ref().id(),late.ref().version(),station.id(),station.version(),
                late.zone().getId(),late.start(),late.end(),now,null,10);
        for (var time : List.of(late.start(),midnight.minusNanos(1))) {
            var schedule = new Schedule(publication,List.of(source),time,false);
            assertEquals(List.of(late), PickupSlotSelection.candidates(route,schedule,network,() -> {},null,true));
            assertTrue(PickupSlotSelection.candidates(route,schedule,network,() -> {},null,false).isEmpty());
            LockedPickupNetwork locked = r -> new PickupOffer(publication,source,time);
            assertEquals(station, PickupSlotSelection.current(physical,locked,route,late,network,() -> {},true).station());
            assertThrows(IllegalStateException.class, () ->
                    PickupSlotSelection.current(physical,locked,route,late,network,() -> {},false));
            class Recovery implements PickupWindowAccess, CarrierNetworkReads.Access {
                public void requireNetworkFacts() {}
                public void requireCurrent(Object resource) {}
                public boolean futureOnly() { return true; }
            }
            assertTrue(PickupSlotSelection.candidates(route,schedule,network,new Recovery(),station.id(),true).isEmpty());
            assertThrows(IllegalStateException.class, () ->
                    PickupSlotSelection.current(physical,locked,route,late,network,new Recovery(),true));
        }
        var expired = new Schedule(publication,List.of(source),midnight,false);
        assertTrue(PickupSlotSelection.candidates(route,expired,network,() -> {},null,true).isEmpty());
        assertThrows(IllegalStateException.class, () -> PickupSlotSelection.current(physical,
                r -> new PickupOffer(publication,source,midnight),route,late,network,() -> {},true));
        assertFalse(com.elogistic.backend.dispatch.api.PickupStationHours.covers(
                site,late.start(),midnight.plusNanos(1),true));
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

    private final Object transaction = new Object();
    private final PickupAssignmentHistory.Access sender = (resource, locked) -> assertSame(transaction, resource);

    private final class Dispatch implements PickupAssignmentHistory {
        Observation observed;
        Snapshot lastRead;
        int reads;

        Dispatch(Observation observed) { this.observed = observed; }

        @Override public void initializeFresh(FreshBooking access, Snapshot booked) {
            fail("Sender changes must not create a new baseline");
        }

        @Override public Observation read(Access access, Snapshot locked) {
            reads++;
            lastRead = locked;
            access.requireCurrent(transaction, locked);
            return observed;
        }
    }

    @Test void senderChangesRequireVerifiedAbsenceForThisRequestRevision() {
        var request = ref();
        var s = scheduled(request);
        var current = confirmed(s);
        var free = new Dispatch(new Observation(s, History.NEVER_ASSIGNED));
        assertTrue(beforeAssignment(request, current, free, sender));
        assertSame(s, free.lastRead);
        assertFalse(beforeAssignment(ref(), current, free, sender));
        assertFalse(beforeAssignment(new Ref(request.id(), 1), current, free, sender));
        assertFalse(beforeAssignment(request, current, null, sender));
        assertFalse(beforeAssignment(request, current, free, null));
        assertFalse(beforeAssignment(request, new Cancelled(request), free, sender));
        assertFalse(beforeAssignment(request, null, free, sender));
        for (var state : Unavailable.values()) assertFalse(beforeAssignment(request, state, free, sender));
        assertEquals(1, free.reads);
        assertFalse(beforeAssignment(request, current, new Dispatch(null), sender));
        assertThrows(NullPointerException.class, () -> new Observation(null, History.NEVER_ASSIGNED));
        assertThrows(NullPointerException.class, () -> new Observation(s, null));
        free.observed = new Observation(scheduled(request), History.NEVER_ASSIGNED);
        assertFalse(beforeAssignment(request, current, free, sender));
    }

    @Test void secondRescheduleRequiresFreshHistoryForLatestSnapshotOfSameRequest() {
        var first = scheduled(new Ref(randomUUID(), 1));
        var dispatch = new Dispatch(new Observation(first, History.NEVER_ASSIGNED));
        var revised = new Snapshot(new Ref(first.request().id(), 2), first.booking(), coverage, station, slot, first.parcels());
        var nextSlot = new Slot(ref(), slot.start().plusSeconds(60), slot.end(), slot.zone());
        var nextOffer = new Offer("V1", "A", "ROAD", nextSlot, now, null, 1, List.of(open));
        var current = confirmed(revised);
        assertTrue(reschedule(revised.request(), current, dispatch, sender, route, published, nextSlot, nextOffer, now).isEmpty());
        assertSame(revised, dispatch.lastRead);
        dispatch.observed = new Observation(revised, History.NEVER_ASSIGNED);
        assertTrue(reschedule(revised.request(), current, dispatch, sender, route, published, nextSlot, nextOffer, now).isPresent());
        dispatch.observed = new Observation(revised, History.ASSIGNED);
        assertTrue(reschedule(revised.request(), current, dispatch, sender, route, published, nextSlot, nextOffer, now).isEmpty());
        assertEquals(3, dispatch.reads);
    }

    @Test void senderChangesAdvanceTheLockedVersionAndRetainTheExactMultiParcelBooking() {
        var initial = scheduled(ref());
        var original = new Snapshot(initial.request(), initial.booking(), coverage, station, initial.slot(),
                List.of(initial.parcels().getFirst(), new Binding(randomUUID(), initial.booking().shipmentId())));
        var dispatch = new Dispatch(new Observation(original, History.NEVER_ASSIGNED));
        var current = confirmed(original);
        var newer = new Ref(station.id(), station.version() + 1);
        var latest = offer(List.of(site(newer, "A", "08:00-09:00")), 1);
        var revised = reschedule(original.request(), current, dispatch, sender, route, published, slot, latest, now)
                .orElseThrow();
        assertEquals(new Ref(original.request().id(), 3), revised.request());
        assertEquals(original.booking(), revised.booking());
        assertEquals(original.parcels(), revised.parcels());
        assertEquals(newer, revised.station());
        assertEquals(coverage, revised.coverage());
        assertEquals(slot, revised.slot());
        assertSame(original, current.snapshot());
        var lockedAgain = confirmed(revised);
        assertTrue(cancellationRevision(original.request(), lockedAgain, dispatch, sender).isEmpty());
        assertTrue(cancellationRevision(revised.request(), lockedAgain, dispatch, sender).isEmpty());
        dispatch.observed = new Observation(revised, History.NEVER_ASSIGNED);
        var cancelled = cancellationRevision(revised.request(), lockedAgain, dispatch, sender).orElseThrow();
        assertEquals(new Ref(original.request().id(), 4), cancelled);
        assertTrue(cancellationRevision(cancelled, new Cancelled(cancelled), dispatch, sender).isEmpty());
    }

    @Test void senderChangesNeverWrapOrReuseAnExhaustedRequestRevision() {
        var request = new Ref(randomUUID(), Long.MAX_VALUE);
        var s = scheduled(request);
        var dispatch = new Dispatch(new Observation(s, History.NEVER_ASSIGNED));
        assertTrue(cancellationRevision(request, confirmed(s), dispatch, sender).isEmpty());
        assertTrue(reschedule(request, confirmed(s), dispatch, sender, route, published, slot, offer, now).isEmpty());
    }

    @Test void deniedSenderAccessStopsBothActionsInsideDispatchRead() {
        var s = scheduled(ref());
        var current = confirmed(s);
        var free = new Dispatch(new Observation(s, History.NEVER_ASSIGNED));
        PickupAssignmentHistory.Access denied = (resource, locked) -> {
            assertSame(transaction, resource);
            assertSame(s, locked);
            throw new SecurityException();
        };
        assertThrows(SecurityException.class, () -> beforeAssignment(s.request(), current, free, denied));
        assertThrows(SecurityException.class, () -> cancellationRevision(s.request(), current, free, denied));
        assertThrows(SecurityException.class, () ->
                reschedule(s.request(), current, free, denied, route, published, slot, offer, now));
    }

    @Test void assignmentOrLostSourceBlocksBothSenderActionsOnRecheck() {
        var s = scheduled(ref());
        var current = confirmed(s);
        assertTrue(reschedule(s.request(), current, new Dispatch(new Observation(s, History.NEVER_ASSIGNED)), sender,
                route, published, slot, offer, now).isPresent());
        for (var status : List.of(History.ASSIGNED, History.UNAVAILABLE)) {
            var changed = new Dispatch(new Observation(s, status));
            assertFalse(beforeAssignment(s.request(), current, changed, sender));
            assertTrue(cancellationRevision(s.request(), current, changed, sender).isEmpty());
            assertTrue(reschedule(s.request(), current, changed, sender, route, published, slot, offer, now).isEmpty());
        }
    }

    @Test void rescheduleRechecksStationServiceCoverageAndTimeWithoutEditingTheBooking() {
        var s = scheduled(ref());
        var current = confirmed(s);
        var free = new Dispatch(new Observation(s, History.NEVER_ASSIGNED));
        var elsewhere = offer(List.of(site(ref(), "A", "08:00-09:00")), 1);
        assertTrue(reschedule(s.request(), current, free, sender, route, published, slot, elsewhere, now).isEmpty());
        assertTrue(reschedule(s.request(), current, free, sender, route, null, slot, offer, now).isEmpty());
        assertTrue(reschedule(s.request(), current, free, sender, route, published, slot, offer, slot.end()).isEmpty());
        var different = new BookedService("V1", "OTHER", "A", "B");
        assertTrue(reschedule(s.request(), current, free, sender, different, published, slot, offer, now).isEmpty());
        var next = reschedule(s.request(), current, free, sender, route, published, slot, offer, now).orElseThrow();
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
            assertEquals(version == 3, reschedule(s.request(), confirmed(s), new Dispatch(new Observation(s, History.NEVER_ASSIGNED)), sender,
                    route, published, replacement, changed, now).isPresent());
        }
    }
}
