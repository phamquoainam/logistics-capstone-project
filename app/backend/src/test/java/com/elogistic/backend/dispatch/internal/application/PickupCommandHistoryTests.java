package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
import com.elogistic.backend.dispatch.internal.application.PickupCollection.*;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory.*;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.application.PickupCommandHistory.*;
import static com.elogistic.backend.dispatch.internal.application.PickupCommandHistory.Status.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupCommandHistoryTests implements PickupCommandHistory.Source {
    private final Object tx = new Object();
    private final UUID key = randomUUID(), shipment = randomUUID();
    private final Target task = new Target(randomUUID(), ref(), ref(), ref(), ref());
    private final Instant start = Instant.EPOCH, time = start.plusSeconds(30);
    private final Slot slot = new Slot(ref(), start, time.plusSeconds(20), ZoneOffset.UTC);
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Snapshot load = new Snapshot(task.request(), new Booking(ref(), randomUUID(), shipment),
            ref(), task.station(), slot, List.of(a, b));
    private final Recorded first = recorded(randomUUID(), task, a, start);
    private final Recorded second = recorded(randomUUID(), task, b, time);
    private final List<UUID> ids = List.of(first.id(), second.id());
    private final Collected proof = new Collected(randomUUID(), ids);
    private final String label = code(a);
    private Lookup row;
    private boolean revoked, revokeOnRead;
    private int reads;

    private static Recorded recorded(UUID id, Target target, Binding parcel, Instant at) {
        return new Recorded(id, target, parcel, at, PickupCommandHistory.labelHash(code(parcel)));
    }
    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static String code(Binding item) { return "AP-P-" + item.parcelId().toString().replace("-", ""); }
    private Receipt receipt(Outcome outcome) { return new Receipt(key, task, time, outcome); }
    private Entry complete() { return new Entry(receipt(proof), load, start, List.of(first, second)); }
    private Resolution retryWith(Command command) { return retry(this, tx, key, task, command); }
    private Resolution recoverOriginal() { return recover(this, tx, key, task); }

    @Override public void requireRecovery(Object resource, Target target) {
        if (resource != tx || !task.equals(target) || revoked) throw new SecurityException();
    }
    @Override public Lookup lockAndRead(Object resource, UUID operation, Target target) {
        requireRecovery(resource, target);
        assertEquals(key, operation);
        revoked = revokeOnRead;
        reads++;
        return row;
    }

    @Test void lostResponseRecoversOriginalWithoutRequiringAnOpenAttemptOrCurrentSlot() {
        row = complete();
        assertEquals(new Original(receipt(proof)), recoverOriginal());
        assertEquals(new Original(receipt(proof)), retryWith(new Confirm(true, ids.reversed())));
        assertEquals(CONFLICT, retryWith(new Confirm(false, ids)));
        assertEquals(CONFLICT, retryWith(new Confirm(true, List.of(first.id(), first.id()))));
        assertEquals(CONFLICT, retryWith(new Fail(Reason.INACCESSIBLE)));
    }

    @Test void scanReplayRequiresExactLabelAndBindingAndDoesNotReturnTheBarcode() {
        var saved = new Receipt(key, task, start, new Scanned(first.id(), a));
        row = new Entry(saved, load, start, List.of(first));
        assertEquals(new Original(saved), retryWith(new Scan(a, label)));
        assertFalse(recoverOriginal().toString().contains(label));
        assertEquals(CONFLICT, retryWith(new Scan(b, label)));
        assertEquals(CONFLICT, retryWith(new Scan(a, code(b))));
        assertEquals(CONFLICT, retryWith(new Scan(a, label + " ")));
        assertEquals(CONFLICT, retryWith(new Confirm(true, ids)));
    }

    @Test void missingOrMalformedLabelDigestInvalidatesStoredScansEvenForACompleteLoad() {
        assertFalse(first.toString().contains(first.labelSha256()));
        for (var bad : java.util.Arrays.asList(null, "", "x".repeat(64), "0".repeat(63), label)) {
            var invalid = new Recorded(first.id(), task, a, start, bad);
            row = new Entry(receipt(proof), load, start, List.of(invalid, second));
            assertEquals(UNAVAILABLE, recoverOriginal());
            row = new Entry(new Receipt(key, task, start, new Scanned(first.id(), a)), load, start, List.of(invalid));
            assertEquals(UNAVAILABLE, retryWith(new Scan(a, label)));
        }
    }

    @Test void failureRetainsItsReasonAndCannotBecomeSuccessOnRetry() {
        var saved = receipt(new Failed(Reason.SENDER_ABSENT));
        row = new Entry(saved, load, start, List.of(first));
        assertEquals(new Original(saved), retryWith(new Fail(Reason.SENDER_ABSENT)));
        assertEquals(CONFLICT, retryWith(new Fail(Reason.INACCESSIBLE)));
        assertEquals(CONFLICT, retryWith(new Confirm(true, ids)));
        row = new Entry(receipt(new Failed(null)), load, start, List.of());
        assertEquals(UNAVAILABLE, recoverOriginal());
    }

    @Test void absentRowUnknownKeyOrUnreadableHistoryCannotStartASecondWrite() {
        assertEquals(UNAVAILABLE, retryWith(new Confirm(true, ids)));
        row = Missing.UNAVAILABLE;
        assertEquals(UNAVAILABLE, recoverOriginal());
        row = Missing.VERIFIED_UNUSED;
        assertEquals(UNAVAILABLE, recover(this, tx, new UUID(0, 0), task));
        assertEquals(UNUSED, retryWith(new Confirm(true, ids)));
        assertEquals(UNAVAILABLE, retryWith(null));
    }

    @Test void inaccessibleOrRevokedReceiptNeverLeavesTheTransaction() {
        row = complete();
        var foreign = new Target(randomUUID(), task.station(), task.request(), task.assignment(), task.attempt());
        assertThrows(SecurityException.class, () -> recover(this, tx, key, foreign));
        assertThrows(SecurityException.class, () -> recover(this, new Object(), key, task));
        assertEquals(0, reads);
        revokeOnRead = true;
        assertThrows(SecurityException.class, this::recoverOriginal);
        assertEquals(1, reads);
    }

    @Test void rejectsUnrelatedKeyStaleAttemptAndIncorrectOriginalWindow() {
        var different = new Target(task.courier(), task.station(), task.request(), task.assignment(), ref());
        for (var wrong : List.of(new Receipt(randomUUID(), task, time, proof),
                new Receipt(key, different, time, proof), new Receipt(key, task, slot.end(), proof),
                new Receipt(key, task, start.minusSeconds(1), proof))) {
            row = new Entry(wrong, load, start, List.of(first, second));
            assertEquals(UNAVAILABLE, recoverOriginal());
        }
    }

    @Test void corruptProofIncompleteScansOrRepeatedParcelCannotRecoverSuccess() {
        for (var bad : List.of(recorded(first.id(), task, b, time),
                recorded(second.id(), task, a, time), recorded(second.id(), task, b, time.plusSeconds(1)),
                recorded(second.id(), task, new Binding(b.parcelId(), randomUUID()), time))) {
            row = new Entry(receipt(proof), load, start, List.of(first, bad));
            assertEquals(UNAVAILABLE, recoverOriginal());
        }
        row = new Entry(receipt(proof), load, start, List.of(first));
        assertEquals(UNAVAILABLE, recoverOriginal());
        row = new Entry(receipt(new Collected(null, ids)), load, start, List.of(first, second));
        assertEquals(UNAVAILABLE, recoverOriginal());
    }
}
