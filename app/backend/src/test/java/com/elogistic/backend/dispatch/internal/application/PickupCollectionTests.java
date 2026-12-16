package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.application.PickupCollection.Decision.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupCollectionTests implements Source, PickupRequestReads {
    private final Object tx = new Object();
    private final Instant start = Instant.EPOCH, now = start.plusSeconds(20), end = start.plusSeconds(60);
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Slot slot = new Slot(ref(), start, end, ZoneOffset.UTC);
    private final Binding a = new Binding(randomUUID(), booking.shipmentId());
    private final Binding b = new Binding(randomUUID(), booking.shipmentId());
    private final Snapshot booked = new Snapshot(ref(), booking, ref(), ref(), slot, List.of(a, b));
    private final Target task = new Target(randomUUID(), booked.station(), booked.request(), ref(), ref());
    private final Recorded first = new Recorded(randomUUID(), task, a, start);
    private final Recorded second = new Recorded(randomUUID(), task, b, now);
    private final Confirm confirm = new Confirm(true, List.of(first.id(), second.id()));
    private Result orders = new Current(booked, booking, List.of(b, a));
    private Open open = active(List.of(first, second));
    private boolean revoked, revokeOnScan;
    private int scans, locks;

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref ref) { return new Ref(ref.id(), ref.version()+1); }
    private static String label(Binding item) { return "AP-P-" + item.parcelId().toString().replace("-", ""); }
    private Open active(List<Recorded> items) {
        return new Open(task, booked, start, now, Possession.VERIFIED_UNHELD, items);
    }

    @Override public void requireCurrent(Object resource, Purpose purpose, Ref request, UUID station) {
        assertSame(tx, resource);
        assertEquals(Purpose.COLLECTION, purpose);
        assertEquals(task.request(), request);
        assertEquals(task.station().id(), station);
        if (revoked) throw new SecurityException();
    }
    @Override public void requireCourier(Object resource, Target target) {
        if (resource != tx || !task.equals(target) || revoked) throw new SecurityException();
    }
    @Override public Open lockOpen(Object resource, Target target) {
        requireCourier(resource, target);
        locks++;
        return open;
    }
    @Override public <T> T currentForReceiving(Access access, Ref id, Function<View,T> callback) { throw new AssertionError(); }
    @Override public <T> T currentForAssignment(Access access, Ref id, Function<View,T> callback) { throw new AssertionError(); }
    @Override public <T> T currentForCollection(Access access, Ref id, Function<View,T> callback) {
        access.requireCurrent(tx, Purpose.COLLECTION, id, booked.station().id());
        return callback.apply(new View() {
            public Result result() { return orders; }
            public void requireCurrent(Object resource) { access.requireCurrent(resource, Purpose.COLLECTION, id, booked.station().id()); }
            public void requireCollectionScan(Object resource, Binding expected, String code) {
                requireCurrent(resource);
                assertTrue(booked.parcels().contains(expected));
                assertTrue(locks > 0);
                scans++;
                if (!label(expected).equals(code)) throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
                revoked = revokeOnScan;
            }
        });
    }
    private Decision check(Command command) { return PickupCollection.review(this, this, tx, task, command); }

    @Test void originalScansUseCollectionAuthorityAndNoGlobalLookup() {
        open = active(List.of());
        assertEquals(RECORD_SCAN, check(new Scan(a, label(a))));
        assertEquals(RECORD_SCAN, check(new Scan(b, label(b))));
        assertEquals(UNKNOWN_LABEL, check(new Scan(a, label(b))));
        assertEquals(UNKNOWN_LABEL, check(new Scan(a, label(a) + " ")));
        assertEquals(UNKNOWN_LABEL, check(new Scan(new Binding(a.parcelId(), randomUUID()), label(a))));
        assertEquals(4, scans);
        assertFalse(new Scan(a, label(a)).toString().contains(label(a)));
    }

    @Test void duplicateAndPartialScansCannotCompleteOrReplaceActualConfirmation() {
        open = active(List.of(first));
        assertEquals(DUPLICATE, check(new Scan(a, label(a))));
        assertEquals(INCOMPLETE, check(confirm));
        open = active(List.of(second, first));
        assertEquals(INCOMPLETE, check(new Confirm(false, confirm.scanIds())));
        assertEquals(INCOMPLETE, check(new Confirm(true, List.of(first.id(), first.id()))));
        assertEquals(INCOMPLETE, check(new Confirm(true, List.of(first.id(), randomUUID()))));
        assertEquals(RECORD_COLLECTION, check(confirm));
    }

    @Test void revokedCourierWrongResourceAndMidScanRevocationAbort() {
        var other = new Target(randomUUID(), task.station(), task.request(), task.assignment(), task.attempt());
        assertThrows(SecurityException.class, () -> PickupCollection.review(this, this, tx, other, confirm));
        assertThrows(SecurityException.class, () -> PickupCollection.review(this, this, new Object(), task, confirm));
        assertEquals(0, locks);
        open = active(List.of());
        revokeOnScan = true;
        assertThrows(SecurityException.class, () -> check(new Scan(a, label(a))));
        assertThrows(SecurityException.class, () -> check(confirm));
        assertEquals(1, locks);
    }

    @Test void failureRequiresOneOfFourReasonsAndNeverReturnsCollection() {
        open = active(List.of(first));
        assertEquals(INCOMPLETE, check(new Fail(null)));
        assertEquals(4, Reason.values().length);
        for (var reason : Reason.values()) assertEquals(RECORD_FAILURE, check(new Fail(reason)));
        assertEquals(0, scans);
    }

    @Test void changedAssignmentAttemptOrSnapshotNeverDisclosesLabelValidity() {
        for (var changed : List.of(
                new Target(randomUUID(), task.station(), task.request(), task.assignment(), task.attempt()),
                new Target(task.courier(), task.station(), task.request(), next(task.assignment()), task.attempt()),
                new Target(task.courier(), task.station(), task.request(), task.assignment(), next(task.attempt())))) {
            open = new Open(changed, booked, start, now, Possession.VERIFIED_UNHELD, List.of());
            assertEquals(STALE, check(new Scan(a, label(a))));
        }
        var other = new Snapshot(task.request(), booking, ref(), task.station(), slot, booked.parcels());
        open = new Open(task, other, start, now, Possession.VERIFIED_UNHELD, List.of());
        assertEquals(STALE, check(new Scan(a, label(a))));
        assertEquals(0, scans);
    }

    @Test void cancelOrUnknownSourceStopsBeforeReadingTheAssignment() {
        orders = new Cancelled(next(task.request()));
        assertEquals(UNAVAILABLE, check(confirm));
        orders = Unavailable.INCOMPLETE;
        assertEquals(UNAVAILABLE, check(new Fail(Reason.INACCESSIBLE)));
        assertEquals(0, locks);
    }

    @Test void requiresPositiveNoCustodyObservationAndAnOpenAttempt() {
        open = null;
        assertEquals(UNAVAILABLE, check(confirm));
        open = new Open(task, booked, start, now, Possession.UNAVAILABLE, List.of());
        assertEquals(UNAVAILABLE, check(new Scan(a, label(a))));
        open = new Open(task, booked, start, now, Possession.HELD, List.of(first, second));
        assertEquals(CUSTODY_CONFLICT, check(confirm));
    }

    @Test void serverWindowIncludesStartAndExcludesEndForEveryCommand() {
        open = new Open(task, booked, start, start, Possession.VERIFIED_UNHELD, List.of());
        assertEquals(RECORD_SCAN, check(new Scan(a, label(a))));
        for (var time : List.of(start.minusSeconds(1), end, end.plusSeconds(1))) {
            open = new Open(task, booked, start, time, Possession.VERIFIED_UNHELD, List.of(first, second));
            assertEquals(OUTSIDE_WINDOW, check(confirm));
            assertEquals(OUTSIDE_WINDOW, check(new Scan(b, label(b))));
            assertEquals(OUTSIDE_WINDOW, check(new Fail(Reason.SENDER_ABSENT)));
        }
    }

    @Test void forgedOrReusedScanRecordsInvalidateTheWholeLoad() {
        var previous = new Target(task.courier(), task.station(), task.request(), task.assignment(), ref());
        for (var bad : List.of(new Recorded(first.id(), task, b, now), new Recorded(second.id(), previous, b, now),
                new Recorded(second.id(), task, a, now), new Recorded(second.id(), task, b, start.minusSeconds(1)),
                new Recorded(second.id(), task, b, now.plusSeconds(1)),
                new Recorded(second.id(), task, new Binding(b.parcelId(), randomUUID()), now))) {
            open = active(List.of(first, bad));
            assertEquals(UNAVAILABLE, check(confirm));
        }
    }
}
