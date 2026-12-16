package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;

import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.orders.api.PickupRequestReads.Booking;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Result.*;
import static com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.check;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupAssignmentPolicyTests {
    private final UUID booking = randomUUID(), quote = randomUUID(), shipment = randomUUID(), courier = randomUUID();
    private final Ref request = ref(), station = ref(), decision = ref();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Instant start = Instant.parse("2026-12-16T01:00:00Z");
    private final Slot slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Slot other = new Slot(new Ref(slot.ref().id(), 2), start, slot.end(), slot.zone());
    private final Snapshot chosen = load(request, List.of(a, b));
    private final Coverage coverage = new Coverage(request, decision, slot, List.of(station));
    private final Availability available = new Availability(courier, station, slot);

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private Snapshot load(Ref revision, List<Binding> parcels) {
        return new Snapshot(revision, new Booking(new Ref(booking, 2), quote, shipment), decision, station, slot, parcels);
    }
    private Current source(RequestState state, AssignmentState assignment, Snapshot selection) {
        return new Current("TEST", true, state, assignment, selection, coverage, available, start);
    }
    private Result review(Coverage network, Availability availability, Instant now) {
        return check(chosen, station.id(), courier, new Current("LOCAL", true, RequestState.OPEN,
                AssignmentState.NONE, chosen, network, availability, now));
    }

    @Test void assignmentRequiresTheOriginalBookingAndCurrentStationHours() {
        var resource = new Object();
        var orders = new PickupOrdersFixture(resource, chosen, PickupRequestReads.Purpose.ASSIGNMENT);
        var active = source(RequestState.OPEN, AssignmentState.NONE, chosen);
        java.util.function.Function<String, SiteDetail> site = hours -> new SiteDetail(station.id(), "TEST",
                "Station", "STATION", "ACTIVE", station.version(), null, "A1", null, null, slot.zone().getId(),
                java.util.Map.of("WED", List.of(hours)), List.of("SITE_READ"), start.minusSeconds(3600), null,
                "SIMULATION", List.of());
        java.util.function.Function<String, Result> checkHours = hours -> PickupAssignmentPolicy.currentForAssignment(
                orders, orders, resource, chosen, station.id(), courier, () -> active, () -> site.apply(hours));
        assertEquals(ELIGIBLE, checkHours.apply("08:00-09:00"));
        assertEquals(OUTSIDE_SCOPE, checkHours.apply("08:00-08:59"));
        assertEquals(4, orders.checks);
        var newBooking = new Booking(new Ref(booking, 3), quote, shipment);
        var stale = new Snapshot(request, newBooking, decision, station, slot, chosen.parcels());
        orders.value = new PickupRequestReads.Current(stale, newBooking, chosen.parcels());
        assertEquals(STALE_SELECTION, checkHours.apply("08:00-09:00"));
        orders.value = new PickupRequestReads.Cancelled(new Ref(request.id(), 2));
        assertEquals(CANCELLED, checkHours.apply("08:00-09:00"));
        orders.value = PickupRequestReads.Unavailable.INCOMPLETE;
        assertEquals(UNAVAILABLE, checkHours.apply("08:00-09:00"));
        orders.revoke = true;
        assertThrows(IllegalStateException.class, () -> checkHours.apply("08:00-09:00"));
    }

    @Test void onlyExactBookedParcelsAreEligibleRegardlessOfOrder() {
        assertEquals(ELIGIBLE, check(chosen, station.id(), courier,
                source(RequestState.OPEN, AssignmentState.NONE, load(request, List.of(b, a)))));
        for (var changed : List.of(List.of(a), List.of(a, new Binding(randomUUID(), shipment))))
            assertEquals(STALE_SELECTION, check(chosen, station.id(), courier,
                    source(RequestState.OPEN, AssignmentState.NONE, load(request, changed))));
        assertThrows(IllegalArgumentException.class, () -> load(request, List.of(a, a)));
        assertThrows(IllegalArgumentException.class, () -> load(request, List.of(new Binding(a.parcelId(), randomUUID()))));
        assertThrows(IllegalArgumentException.class, () -> load(request, List.of()));
    }

    @Test void cancellationRescheduleAndAnyExistingAssignmentRemoveTheOldChoice() {
        var changed = load(new Ref(request.id(), 2), List.of(a, b));
        assertEquals(CANCELLED, check(chosen, station.id(), courier, source(RequestState.CANCELLED, null, changed)));
        assertEquals(STALE_SELECTION, check(chosen, station.id(), courier,
                source(RequestState.OPEN, AssignmentState.NONE, changed)));
        assertEquals(ALREADY_ASSIGNED, check(chosen, station.id(), courier,
                source(RequestState.OPEN, AssignmentState.ACTIVE, chosen)));
        assertEquals(ALREADY_ASSIGNED, check(chosen, station.id(), courier,
                source(RequestState.ASSIGNED, AssignmentState.NONE, chosen)));
        assertEquals(UNAVAILABLE, check(chosen, station.id(), courier, source(RequestState.OPEN, null, chosen)));
    }

    @Test void neitherAnAmbiguousStationNorAChangedCoverageVersionCanAssign() {
        for (var stations : List.of(List.<Ref>of(), List.of(station, ref())))
            assertEquals(UNAVAILABLE, review(new Coverage(request, decision, slot, stations), available, start));
        assertEquals(UNAVAILABLE, review(null, available, start));
        assertEquals(STALE_SELECTION, review(new Coverage(request, new Ref(decision.id(), 2), slot,
                List.of(station)), available, start));
        assertEquals(DIFFERENT_STATION, review(new Coverage(request, decision, slot,
                List.of(new Ref(station.id(), 2))), available, start));
        assertEquals(DIFFERENT_STATION, check(chosen, randomUUID(), courier,
                source(RequestState.OPEN, AssignmentState.NONE, chosen)));
    }

    @Test void courierAndSlotMustStillMatchAtServerTime() {
        assertEquals(ELIGIBLE, review(coverage, available, start.minusSeconds(300)));
        assertEquals(ELIGIBLE, review(coverage, available, slot.end().minusNanos(1)));
        assertEquals(SLOT_EXPIRED, review(coverage, available, slot.end()));
        assertEquals(STALE_SELECTION, review(new Coverage(request, decision, other, List.of(station)), available, start));
        assertEquals(UNAVAILABLE, review(coverage, null, start));
        for (var mismatch : List.of(new Availability(randomUUID(), station, slot),
                new Availability(courier, ref(), slot), new Availability(courier, station, other)))
            assertEquals(COURIER_UNAVAILABLE, review(coverage, mismatch, start));
    }

    @Test void onlyVerifiedLocalOrTestPickupCanEnterThePool() {
        for (var source : List.of(new Current("PRODUCTION", true, RequestState.OPEN, AssignmentState.NONE,
                chosen, coverage, available, start), new Current("LOCAL", false, RequestState.OPEN,
                AssignmentState.NONE, chosen, coverage, available, start),
                source(RequestState.INELIGIBLE, AssignmentState.NONE, chosen)))
            assertEquals(OUTSIDE_SCOPE, check(chosen, station.id(), courier, source));
        assertEquals(UNAVAILABLE, check(chosen, station.id(), courier, null));
    }
}
