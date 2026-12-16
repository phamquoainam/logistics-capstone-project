package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.PickupRequestReads.Booking;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.*;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.currentForReceiving;
import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupAssignmentReadsTests {
    private final UUID actor = randomUUID(), shipment = randomUUID(), courier = randomUUID();
    private final Ref request = ref(), station = ref(), assignment = ref(), attempt = ref(), coverage = ref();
    private final Object transaction = new Object();
    private final Instant now = Instant.parse("2026-12-16T01:30:00Z");
    private final Slot slot = new Slot(ref(), now.minusSeconds(60), now.plusSeconds(60), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Snapshot booked = new Snapshot(request, new Booking(ref(), randomUUID(), shipment), coverage, station, slot, List.of(a, b));
    private final Handoff active = new Handoff(revision(request), revision(assignment), shipment, courier, station.id());
    private final List<Held> held = List.of(new Held(a, courier, 1), new Held(b, courier, 1));
    private final Collected collected = new Collected(randomUUID(), active, held);
    private final Proof proof = new Proof(attempt, now, booked, collected);
    private final Target target = new Target(actor, station, request, assignment, attempt, collected.proofId());

    private final PickupOrdersFixture orders = new PickupOrdersFixture(transaction, booked, PickupRequestReads.Purpose.RECEIVING);
    private StationScan scan(Binding parcel) {
        return new StationScan(randomUUID(), new Receiving(collected.proofId(), station.id(), actor), parcel, now.plusSeconds(3600), booked.parcels().getFirst().equals(parcel) ? "scan-A" : "scan-B");
    }

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref ref) { return new Ref(ref.id(), ref.version() + 1); }
    private static Revision revision(Ref ref) { return new Revision(ref.id(), ref.version()); }

    private final class Issued implements Source {
        Dispatch snapshot = new Dispatch(active, proof, held);
        int checks, reads;
        boolean revokedDuringRead;
        public void requireCurrent(Object resource, UUID staff, Ref admitted) {
            if (resource != transaction || !actor.equals(staff) || !station.equals(admitted)
                    || (revokedDuringRead && reads > 0)) throw new IllegalStateException("DENIED");
            checks++;
        }
        public Dispatch read(Ref key) {
            assertEquals(attempt, key);
            reads++;
            return snapshot;
        }
    }

    private Result review(Dispatch snapshot) {
        var source = new Issued();
        source.snapshot = snapshot;
        return currentForReceiving(orders, orders, source, transaction, target, List.of(scan(b), scan(a)));
    }

    @Test void receivingNeedsACommittedProofAndEveryActualStationScan() {
        var source = new Issued();
        assertEquals(MISSING_SCAN, currentForReceiving(orders, orders, source, transaction, target, List.of(scan(a))));
        assertEquals(EXACT_SET, currentForReceiving(orders, orders, source, transaction, target, List.of(scan(b), scan(a))));
        assertEquals(6, source.checks);
        assertEquals(4, orders.checks);
        var before = new StationScan(randomUUID(), scan(a).receiving(), a, now.minusSeconds(1));
        assertEquals(SOURCE_UNAVAILABLE, currentForReceiving(orders, orders, source, transaction, target, List.of(before, scan(b))));
        var foreign = new StationScan(randomUUID(), new Receiving(collected.proofId(), station.id(), randomUUID()), a, now);
        assertEquals(UNEXPECTED_SCAN, currentForReceiving(orders, orders, source, transaction, target, List.of(foreign, scan(b))));
        assertEquals(SOURCE_UNAVAILABLE, review(null));

        assertEquals(SOURCE_UNAVAILABLE, review(new Dispatch(active, null, held)));
        assertEquals(SOURCE_UNAVAILABLE, review(new Dispatch(active,
                new Proof(attempt, null, booked, collected), held)));
    }

    @Test void newlyObservedProofOrAssignmentCannotReuseTheOpenScanSet() {
        for (var replacement : List.of(new Proof(next(attempt), now, booked, collected),
                new Proof(attempt, now, booked, new Collected(randomUUID(), active, held)))) {
            assertEquals(SOURCE_UNAVAILABLE, review(new Dispatch(active, replacement, held)));
        }
        var newer = new Handoff(revision(request), revision(next(assignment)), shipment, courier, station.id());
        var revised = new Proof(attempt, now, booked, new Collected(collected.proofId(), newer, held));
        assertEquals(SOURCE_UNAVAILABLE, review(new Dispatch(newer, revised, held)));
    }

    @Test void changedRequestBookingCoverageOrStationCannotReuseAProof() {
        for (var current : List.of(
                new Snapshot(next(request), booked.booking(), coverage, station, slot, List.of(a, b)),
                new Snapshot(request, new Booking(ref(), randomUUID(), shipment), coverage, station, slot, List.of(a, b)),
                new Snapshot(request, booked.booking(), next(coverage), station, slot, List.of(a, b)),
                new Snapshot(request, booked.booking(), coverage, next(station), slot, List.of(a, b)),
                new Snapshot(request, booked.booking(), coverage, station, slot, List.of(a)))) {
            orders.value = new PickupRequestReads.Current(current, current.booking(), current.parcels());
            assertEquals(STALE_PICKUP, review(new Dispatch(active, proof, held)));
        }
        var elsewhere = new Snapshot(request, booked.booking(), coverage, ref(), slot, List.of(a, b));
        orders.value = new PickupRequestReads.Current(elsewhere, elsewhere.booking(), elsewhere.parcels());
        assertEquals(DIFFERENT_STATION, review(new Dispatch(active, proof, held)));
    }

    @Test void receiptHistoryCannotReplaceCurrentFirstCourierPossession() {
        var moved = List.of(held.getFirst(), new Held(b, courier, 3));
        assertEquals(CUSTODY_MISMATCH, review(new Dispatch(active, proof, moved)));
        var later = new Proof(attempt, now, booked, new Collected(collected.proofId(), active, moved));
        assertEquals(CUSTODY_MISMATCH, review(new Dispatch(active, later, moved)));
        var duplicate = new Collected(collected.proofId(), active, List.of(held.getFirst(), held.getFirst()));
        assertEquals(STALE_PICKUP, review(new Dispatch(active, new Proof(attempt, now, booked, duplicate), held)));
    }

    @Test void cancelledUnavailableOrRevokedOrdersCannotOpenAnInboundReceipt() {
        var source = new Issued();
        orders.value = new PickupRequestReads.Cancelled(request);
        assertEquals(STALE_PICKUP, currentForReceiving(orders, orders, source, transaction, target, List.of()));
        orders.value = PickupRequestReads.Unavailable.SOURCE_UNAVAILABLE;
        assertEquals(SOURCE_UNAVAILABLE, currentForReceiving(orders, orders, source, transaction, target, List.of()));
        assertEquals(0, source.reads);
        orders.value = new PickupRequestReads.Current(booked, booked.booking(), booked.parcels());
        orders.revoke = true;
        assertThrows(IllegalStateException.class, () -> review(new Dispatch(active, proof, held)));
    }

    @Test void wrongActorStationOrTransactionCannotReadAndRevocationStopsProjection() {
        var source = new Issued();
        var other = new Target(randomUUID(), station, request, assignment, attempt, collected.proofId());
        var stale = new Target(actor, next(station), request, assignment, attempt, collected.proofId());
        assertThrows(IllegalStateException.class, () -> currentForReceiving(orders, orders, source, transaction, other, List.of()));
        assertThrows(IllegalStateException.class, () -> currentForReceiving(orders, orders, source, transaction, stale, List.of()));
        assertThrows(IllegalStateException.class, () -> currentForReceiving(orders, orders, source, new Object(), target, List.of()));
        assertEquals(0, source.reads);
        source.revokedDuringRead = true;
        assertThrows(IllegalStateException.class, () -> currentForReceiving(orders, orders, source, transaction, target, List.of(scan(a), scan(b))));
        assertEquals(1, source.reads);
    }
}
