package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.*;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.api.PickupAssignmentHistory.History.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupAssignmentHistoryTests implements FreshBooking, LockedPickupHistory.Ledger {
    private final Object transaction = new Object();
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Ref station = ref(), request = ref();
    private final List<Binding> items = List.of(new Binding(randomUUID(), booking.shipmentId()),
            new Binding(randomUUID(), booking.shipmentId()));
    private final Snapshot original = selection(request, station, booking, items);
    private final LockedPickupHistory history = new LockedPickupHistory(this);
    private Evidence evidence;
    private boolean deny, revokeDuringRead, replaceResource, invalidInsert;
    private int reads;

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Snapshot selection(Ref request, Ref station, Booking booking, List<Binding> items) {
        var slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneOffset.UTC);
        return new Snapshot(request, booking, ref(), station, slot, items);
    }

    @Override public Object requireLocked(UUID id) {
        assertEquals(request.id(), id);
        return replaceResource && reads > 0 ? new Object() : transaction;
    }
    @Override public void requireCurrent(Object resource, Snapshot locked) {
        assertSame(transaction, resource);
        assertEquals(request.id(), locked.request().id());
        if (deny || (revokeDuringRead && reads > 0)) throw new IllegalStateException("DENIED");
    }
    @Override public void requireNewBooking(Object resource, Snapshot booked) {
        assertSame(transaction, resource);
        assertSame(original, booked);
    }
    @Override public void insertInitial(Snapshot booked) {
        if (evidence != null) throw new IllegalStateException("DUPLICATE");
        if (!invalidInsert) evidence = new Evidence(booked, 0);
    }
    @Override public Evidence completeHistory(UUID id) {
        assertEquals(request.id(), id);
        reads++;
        return evidence;
    }

    @Test void onlyFreshBookingCanEstablishAbsenceOnce() {
        history.initializeFresh(this, original);
        assertEquals(new Observation(original, NEVER_ASSIGNED), history.read(this, original));
        assertThrows(IllegalStateException.class, () -> history.initializeFresh(this, original));
        var later = selection(new Ref(request.id(), 2), station, booking, items);
        assertThrows(IllegalArgumentException.class, () -> history.initializeFresh(this, later));
        assertEquals(new Observation(later, NEVER_ASSIGNED), history.read(this, later));
    }

    @Test void missingIncompleteOrUnverifiedBaselineNeverOpensSenderChanges() {
        assertEquals(UNAVAILABLE, history.read(this, original).history());
        invalidInsert = true;
        assertThrows(IllegalStateException.class, () -> history.initializeFresh(this, original));
        for (var bad : List.of(new Evidence(null, 0), new Evidence(original, -1),
                new Evidence(selection(ref(), station, booking, items), 0),
                new Evidence(selection(request, station, booking, items), 0))) {
            evidence = bad;
            assertEquals(UNAVAILABLE, history.read(this, original).history());
        }
    }

    @Test void anyAssignmentIncludingInactiveHistoryStillBlocksRescheduling() {
        var current = selection(new Ref(request.id(), 3), station, booking, items);
        for (long count : List.of(1L, 3L)) {
            evidence = new Evidence(original, count);
            assertEquals(new Observation(current, ASSIGNED), history.read(this, current));
        }
    }

    @Test void laterSlotCannotChangeBookingStationOrLoad() {
        var next = new Ref(request.id(), 2);
        evidence = new Evidence(original, 0);
        for (var changed : List.of(selection(next, ref(), booking, items),
                selection(next, station, new Booking(ref(), booking.quoteId(), booking.shipmentId()), items),
                selection(next, station, booking, List.of(items.getFirst()))))
            assertEquals(UNAVAILABLE, history.read(this, changed).history());
    }

    @Test void deniedAccessCannotReadOrCreateAndRevocationStopsReturn() {
        deny = true;
        assertThrows(IllegalStateException.class, () -> history.initializeFresh(this, original));
        assertThrows(IllegalStateException.class, () -> history.read(this, original));
        assertNull(evidence);
        assertEquals(0, reads);
        deny = false;
        revokeDuringRead = true;
        evidence = new Evidence(original, 0);
        assertThrows(IllegalStateException.class, () -> history.read(this, original));
    }

    @Test void losingThePhysicalLockAbortsEvenWithAValidInitialRow() {
        replaceResource = true;
        evidence = new Evidence(original, 0);
        assertThrows(IllegalStateException.class, () -> history.read(this, original));
    }
}
