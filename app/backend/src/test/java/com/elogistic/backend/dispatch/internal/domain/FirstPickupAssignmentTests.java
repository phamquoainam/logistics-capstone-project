package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.*;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class FirstPickupAssignmentTests {
    private final Object resource = new Object();
    private final UUID key = randomUUID(), shipment = randomUUID();
    private final Instant start = Instant.parse("2026-12-16T01:00:00Z");
    private final Slot slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Ref station = ref(), assignment = ref();
    private final Snapshot booked = new Snapshot(ref(), new Booking(ref(), randomUUID(), shipment), ref(),
            station, slot, List.of(new Binding(randomUUID(), shipment), new Binding(randomUUID(), shipment)));
    private final Choice choice = new Choice(randomUUID(), station.id(), randomUUID(), booked);
    private final PickupOrdersFixture orders = new PickupOrdersFixture(resource, booked, Purpose.ASSIGNMENT);
    private final Receipt receipt = new Receipt(key, choice, assignment, start);
    private final Journal store = new Journal();

    private static Ref ref() { return new Ref(randomUUID(), 1); }

    private final class Journal implements Store {
        Lookup row = Missing.VERIFIED_UNUSED, after = receipt;
        Evidence history = new Evidence(booked, 0), recorded = new Evidence(booked, 1);
        Instant now = start;
        boolean revoked, revokeOnLookup, revokeOnInsert;
        int writes, reads;

        public void requireCurrent(Object actual, Purpose purpose, Ref request, UUID siteId) {
            orders.requireCurrent(actual, purpose, request, siteId);
        }
        public void requireDispatcher(Object actual, Choice selected) {
            assertSame(resource, actual);
            if (revoked) throw new IllegalStateException("DENIED");
        }
        public Lookup lockAndRead(Object actual, UUID command, Choice selected) {
            assertSame(resource, actual);
            assertEquals(key, command);
            reads++;
            if (revokeOnLookup) revoked = true;
            return row;
        }
        public Evidence completeHistory(UUID id) {
            assertEquals(booked.request().id(), id);
            return history;
        }
        public PickupAssignmentPolicy.Current current(Choice selected) {
            return new PickupAssignmentPolicy.Current("TEST", true, RequestState.OPEN, AssignmentState.NONE, booked,
                    new Coverage(booked.request(), booked.coverage(), slot, List.of(station)),
                    new Availability(choice.courier(), station, slot), now);
        }
        public SiteDetail station() {
            return new SiteDetail(station.id(), "TEST", "Station", "STATION", "ACTIVE", 1,
                    null, "A1", null, null, slot.zone().getId(), Map.of("WED", List.of("08:00-09:00")),
                    List.of("SITE_READ"), start.minusSeconds(3600), null, "SIMULATION", List.of());
        }
        public void insert(UUID command, Choice selected) {
            assertEquals(key, command);
            assertEquals(choice, selected);
            writes++;
            row = after;
            history = recorded;
            if (revokeOnInsert) revoked = true;
        }
    }

    private Receipt submit() { return FirstPickupAssignment.submit(orders, store, resource, key, choice); }

    @Test void lostResponseReturnsTheOriginalAssignmentWithoutReopeningThePool() {
        assertEquals(Missing.VERIFIED_UNUSED, FirstPickupAssignment.recover(store, resource, key, choice));
        assertEquals(0, store.writes);
        assertEquals(receipt, submit());
        orders.value = PickupRequestReads.Unavailable.STALE;
        store.now = slot.end();
        assertEquals(receipt, submit());
        assertEquals(receipt, FirstPickupAssignment.recover(store, resource, key, choice));
        assertEquals(1, store.writes);
        assertEquals(2, orders.checks);
    }

    @Test void changedCourierActorOrLoadCannotReuseTheOriginalKey() {
        store.row = receipt;
        var partial = new Snapshot(booked.request(), booked.booking(), booked.coverage(), station, slot,
                List.of(booked.parcels().getFirst()));
        for (var changed : List.of(new Choice(choice.dispatcher(), station.id(), randomUUID(), booked),
                new Choice(randomUUID(), station.id(), choice.courier(), booked),
                new Choice(choice.dispatcher(), station.id(), choice.courier(), partial))) {
            var error = assertThrows(IllegalStateException.class,
                    () -> FirstPickupAssignment.submit(orders, store, resource, key, changed));
            assertEquals("PICKUP_IDEMPOTENCY_CONFLICT", error.getMessage());
        }
        assertThrows(IllegalStateException.class, () -> new Choice(choice.dispatcher(), randomUUID(), choice.courier(), booked));
        assertEquals(0, store.writes);
    }

    @Test void missingBaselineAndPreviousAssignmentsBlockFirstWrite() {
        store.history = null;
        assertThrows(IllegalStateException.class, this::submit);
        store.history = new Evidence(booked, 1);
        assertEquals("PICKUP_ALREADY_ASSIGNED", assertThrows(IllegalStateException.class, this::submit).getMessage());
        store.history = new Evidence(booked, 0);
        store.row = null;
        assertThrows(IllegalStateException.class, this::submit);
        store.row = Missing.UNAVAILABLE;
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, store.writes);
    }

    @Test void cancelledExpiredOrUnavailableSelectionCannotWrite() {
        store.now = slot.end();
        assertEquals("PICKUP_SLOT_EXPIRED", assertThrows(IllegalStateException.class, this::submit).getMessage());
        store.now = start;
        orders.value = new Cancelled(new Ref(booked.request().id(), 2));
        assertEquals("PICKUP_CANCELLED", assertThrows(IllegalStateException.class, this::submit).getMessage());
        orders.value = PickupRequestReads.Unavailable.INCOMPLETE;
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, store.writes);
    }

    @Test void aWriteCountCannotReplaceReceiptItemsAndHistory() {
        var partial = new Snapshot(booked.request(), booked.booking(), booked.coverage(), station, slot,
                List.of(booked.parcels().getLast()));
        for (Lookup invalid : List.of(Missing.VERIFIED_UNUSED, new Receipt(randomUUID(), choice, assignment, start),
                new Receipt(key, new Choice(choice.dispatcher(), station.id(), choice.courier(), partial), assignment, start),
                new Receipt(key, choice, assignment, slot.end()), new Receipt(key, choice, null, start))) {
            var attempt = new Journal();
            attempt.after = invalid;
            assertThrows(IllegalStateException.class, () -> FirstPickupAssignment.submit(orders, attempt, resource, key, choice));
            assertEquals(1, attempt.writes);
        }
        for (int count : List.of(0, 2)) {
            var attempt = new Journal();
            attempt.recorded = new Evidence(booked, count);
            assertThrows(IllegalStateException.class, () -> FirstPickupAssignment.submit(orders, attempt, resource, key, choice));
            assertEquals(1, attempt.writes);
        }
    }

    @Test void revocationStopsReplayAndInvalidatesAnUncommittedWrite() {
        store.row = receipt;
        store.revoked = true;
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, store.reads);
        store.revoked = false;
        store.revokeOnLookup = true;
        assertThrows(IllegalStateException.class, this::submit);
        assertEquals(0, store.writes);
        var attempt = new Journal();
        attempt.revokeOnInsert = true;
        assertThrows(IllegalStateException.class, () -> FirstPickupAssignment.submit(orders, attempt, resource, key, choice));
        assertEquals(1, attempt.writes);
    }
}
