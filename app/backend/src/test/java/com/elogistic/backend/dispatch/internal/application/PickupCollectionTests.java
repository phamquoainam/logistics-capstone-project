package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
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

class PickupCollectionTests implements Store, PickupRequestReads {
    private final Object tx = new Object();
    private final Instant start = Instant.EPOCH, now = start.plusSeconds(20), end = start.plusSeconds(60);
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Slot slot = new Slot(ref(), start, end, ZoneOffset.UTC);
    private final Binding a = new Binding(randomUUID(), booking.shipmentId());
    private final Binding b = new Binding(randomUUID(), booking.shipmentId());
    private final Snapshot booked = new Snapshot(ref(), booking, ref(), ref(), slot, List.of(a, b));
    private final Target task = new Target(randomUUID(), booked.station(), booked.request(), ref(), ref());
    private final Recorded first = recorded(randomUUID(), task, a, start);
    private final Recorded second = recorded(randomUUID(), task, b, now);
    private final Confirm confirm = new Confirm(true, List.of(first.id(), second.id()));
    private Result orders = new Current(booked, booking, List.of(b, a));
    private Open open = active(List.of(first, second));
    private boolean revoked, revokeOnScan;
    private int scans, locks, digestChecks;
    private boolean legacy;

    private static Recorded recorded(UUID id, Target target, Binding parcel, Instant at) {
        return new Recorded(id, target, parcel, at, PickupCommandHistory.labelHash(label(parcel)));
    }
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
            public void requireRecordedCollectionScan(Object resource, Binding expected, String digest) {
                if (legacy) {
                    View.super.requireRecordedCollectionScan(resource, expected, digest);
                    return;
                }
                requireCurrent(resource);
                assertTrue(locks > 0);
                assertTrue(booked.parcels().contains(expected));
                digestChecks++;
                if (!PickupCommandHistory.labelHash(label(expected)).equals(digest))
                    throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
                revoked = revokeOnScan;
            }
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

    private final UUID key = randomUUID();
    private PickupCommandHistory.Lookup previous = PickupCommandHistory.Missing.VERIFIED_UNUSED;
    private PickupCommandHistory.Lookup saved;
    private int writes;
    private boolean revokeOnWrite;

    @Override public void requireRecovery(Object resource, Target selected) { requireCourier(resource, selected); }
    @Override public PickupCommandHistory.Lookup lockAndRead(Object resource, UUID operation, Target selected) {
        requireCourier(resource, selected);
        assertEquals(key, operation);
        return previous;
    }
    @Override public void append(Object resource, UUID operation, Target selected, Command command) {
        requireCourier(resource, selected);
        assertEquals(key, operation);
        assertEquals(1, ++writes);
        previous = saved;
        revoked = revokeOnWrite;
    }

    private PickupCommandHistory.Receipt submit(Command command) {
        return PickupCollection.submit(this, this, tx, key, task, command);
    }

    @Test void confirmationNeedsExactPersistedReceiptAndRetriesNeverWriteAgain() {
        var receipt = new PickupCommandHistory.Receipt(key, task, now,
                new PickupCommandHistory.Collected(randomUUID(), confirm.scanIds()));
        saved = new PickupCommandHistory.Entry(receipt, booked, start, List.of(first, second));
        assertEquals(receipt, submit(confirm));
        open = null;
        assertEquals(receipt, submit(new Confirm(true, confirm.scanIds().reversed())));
        assertEquals("PICKUP_IDEMPOTENCY_CONFLICT",
                assertThrows(IllegalStateException.class, () -> submit(new Fail(Reason.INACCESSIBLE))).getMessage());
        assertEquals(1, writes);
        assertEquals(1, locks);
    }

    @Test void unknownLookupAndIncompleteCollectionNeverReachTheWriter() {
        previous = null;
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        previous = PickupCommandHistory.Missing.UNAVAILABLE;
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        assertEquals(0, locks);
        previous = PickupCommandHistory.Missing.VERIFIED_UNUSED;
        open = active(List.of(first));
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        assertEquals(0, writes);
    }

    @Test void changedPostWriteResultAbortsInsteadOfReportingSuccess() {
        var receipt = new PickupCommandHistory.Receipt(key, task, now, new PickupCommandHistory.Failed(Reason.GOODS_NOT_READY));
        saved = new PickupCommandHistory.Entry(receipt, booked, start, List.of());
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        assertEquals(1, writes);
    }

    @Test void revokedAfterAppendCannotReturnAReceipt() {
        revokeOnWrite = true;
        saved = new PickupCommandHistory.Entry(new PickupCommandHistory.Receipt(key, task, now,
                new PickupCommandHistory.Failed(Reason.GOODS_NOT_READY)), booked, start, List.of());
        assertThrows(SecurityException.class, () -> submit(new Fail(Reason.GOODS_NOT_READY)));
        assertEquals(1, writes);
    }

    @Test void scanReadBackAndReplayPreserveOriginalOperation() {
        open = active(List.of());
        var receipt = new PickupCommandHistory.Receipt(key, task, now, new PickupCommandHistory.Scanned(second.id(), b));
        saved = new PickupCommandHistory.Entry(receipt, booked, start, List.of(second));
        assertEquals(receipt, submit(new Scan(b, label(b))));
        assertEquals(receipt, submit(new Scan(b, label(b))));
        assertThrows(IllegalStateException.class, () -> submit(new Scan(b, label(a))));
        assertEquals(1, writes);
    }

    @Test void failedAttemptRecoveryReturnsOnlyTheOriginalReason() {
        open = active(List.of(first));
        var receipt = new PickupCommandHistory.Receipt(key, task, now, new PickupCommandHistory.Failed(Reason.INACCESSIBLE));
        saved = new PickupCommandHistory.Entry(receipt, booked, start, List.of(first));
        assertEquals(receipt, submit(new Fail(Reason.INACCESSIBLE)));
        assertEquals(receipt, submit(new Fail(Reason.INACCESSIBLE)));
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        assertEquals(1, writes);
    }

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

    @Test void confirmationRechecksBothOriginalLabelDigestsWithoutRawCodes() {
        assertEquals(RECORD_COLLECTION, check(confirm));
        assertEquals(2, digestChecks);
        assertEquals(0, scans);
        var switched = new Recorded(first.id(), task, a, start, second.labelSha256());
        open = active(List.of(switched, second));
        assertEquals(UNAVAILABLE, check(confirm));
        open = active(List.of(new Recorded(first.id(), task, a, start, null), second));
        assertEquals(UNAVAILABLE, check(confirm));
    }

    @Test void staleAuthorityDuringStoredLabelReviewPreventsConfirmation() {
        revokeOnScan = true;
        assertThrows(SecurityException.class, () -> check(confirm));
        assertEquals(1, digestChecks);
    }

    @Test void unavailableRecordedProviderNeverFallsBackToRawLabelsOrAppends() {
        legacy = true;
        assertEquals("PICKUP_SCAN_UNAVAILABLE",
                assertThrows(IllegalStateException.class, () -> submit(confirm)).getMessage());
        assertEquals(0, writes);
        assertEquals(0, scans);
    }

    @Test void wrongStoredDigestOnPartialLoadStopsBeforeCheckingNextBarcode() {
        var wrong = new Recorded(first.id(), task, a, start, second.labelSha256());
        open = active(List.of(wrong));
        assertEquals(UNAVAILABLE, check(new Scan(b, label(b))));
        assertEquals(1, digestChecks);
        assertEquals(0, scans);
    }

    @Test void originalIdsWithReplacedLabelCannotProduceACollectionReceipt() {
        var wrong = new Recorded(second.id(), task, b, now, first.labelSha256());
        open = active(List.of(first, wrong));
        assertThrows(IllegalStateException.class, () -> submit(confirm));
        assertEquals(2, digestChecks);
        assertEquals(0, writes);
    }

    @Test void forgedOrReusedScanRecordsInvalidateTheWholeLoad() {
        var previous = new Target(task.courier(), task.station(), task.request(), task.assignment(), ref());
        for (var bad : List.of(recorded(first.id(), task, b, now), recorded(second.id(), previous, b, now),
                recorded(second.id(), task, a, now), recorded(second.id(), task, b, start.minusSeconds(1)),
                recorded(second.id(), task, b, now.plusSeconds(1)),
                recorded(second.id(), task, new Binding(b.parcelId(), randomUUID()), now))) {
            open = active(List.of(first, bad));
            assertEquals(UNAVAILABLE, check(confirm));
        }
    }
}
