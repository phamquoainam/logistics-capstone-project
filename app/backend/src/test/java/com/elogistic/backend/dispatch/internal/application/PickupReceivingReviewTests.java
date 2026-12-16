package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.PickupReceivingReview.DispatchFacts;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupReceivingReviewTests {
    private final Object transaction = new Object();
    private final Ref request = ref(), station = ref(), coverage = ref();
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final UUID courier = randomUUID();
    private final Instant start = Instant.parse("2026-12-16T01:00:00Z");
    private final Slot slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Binding a = new Binding(randomUUID(), booking.shipmentId()), b = new Binding(randomUUID(), booking.shipmentId());
    private final Snapshot selected = new Snapshot(request, booking, coverage, station, slot, List.of(a, b));
    private final Receiving receiving = new Receiving(randomUUID(), station.id(), randomUUID());
    private final Handoff handoff = new Handoff(new Revision(request.id(), request.version()),
            new Revision(randomUUID(), 1), booking.shipmentId(), courier, station.id());
    private final List<Held> held = List.of(new Held(b, courier, 1), new Held(a, courier, 1));
    private final Collected proof = new Collected(receiving.proofId(), handoff, held);
    private static final String LEFT = "db938e6e81518350bf902d5339ad04250f7ae6d02a5f8e000fe9e07ac53ecb73";
    private static final String RIGHT = "d4d3be66b4c5ceeedb28adb11e0e4d9b05747f388af516d39b66eadace488b82";
    private final List<StationScan> scans = List.of(new StationScan(randomUUID(), receiving, a, start.plusSeconds(4200), LEFT),
            new StationScan(randomUUID(), receiving, b, start.plusSeconds(4201), RIGHT));
    private final DispatchFacts facts = new DispatchFacts(selected, handoff, proof, held, scans);
    private final Orders orders = new Orders();
    private boolean admitted = true;
    private final Access access = (resource, purpose, actual, site) -> {
        assertSame(transaction, resource);
        assertEquals(Purpose.RECEIVING, purpose);
        assertEquals(request, actual);
        assertEquals(station.id(), site);
        if (!admitted) throw new IllegalStateException("REVOKED");
    };

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref old) { return new Ref(old.id(), old.version() + 1); }

    /** A contract fixture. Only the receiving callback exists here, no DB, custody or IAM claim. */
    private final class Orders implements PickupRequestReads {
        private PickupRequestReads.Result source = new Current(selected, booking, List.of(b, a));
        private boolean inside, valid = true, unavailable, invalidateAfterScan;
        private int scanned, rawChecks;

        public <T> T currentForAssignment(Access a, Ref r, Function<View, T> projection) { throw new AssertionError(); }
        public <T> T currentForCollection(Access a, Ref r, Function<View, T> projection) { throw new AssertionError(); }
        public <T> T currentForReceiving(Access a, Ref r, Function<View, T> projection) {
            assertSame(access, a);
            assertEquals(request, r);
            inside = true;
            try {
                return projection.apply(new View() {
                    public PickupRequestReads.Result result() { return source; }
                    @Override public void requireReceivingScan(Object resource, Binding parcel, String raw) {
                        requireCurrent(resource);
                        rawChecks++;
                        if (!(parcel.equals(PickupReceivingReviewTests.this.a) && "scan-A".equals(raw)
                                || parcel.equals(b) && "scan-B".equals(raw)))
                            throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
                    }
                    @Override public void requireRecordedReceivingScan(Object resource, Binding expected, String digest) {
                        requireCurrent(resource);
                        if (unavailable) View.super.requireRecordedReceivingScan(resource, expected, digest);
                        scanned++;
                        if (!(expected.equals(PickupReceivingReviewTests.this.a) && LEFT.equals(digest)
                                || expected.equals(b) && RIGHT.equals(digest))) throw new IllegalArgumentException("PICKUP_SCAN_MISMATCH");
                        if (invalidateAfterScan) valid = false;
                    }
                    public void requireCurrent(Object resource) {
                        assertSame(transaction, resource);
                        if (!inside || !valid) throw new IllegalStateException("EXPIRED");
                    }
                });
            } finally {
                inside = false;
            }
        }
    }

    private PickupInboundReconciliation.Result review(List<StationScan> observed) {
        return PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> new DispatchFacts(selected, handoff, proof, held, observed));
    }

    @Test void verifiesRawCodesInTheReceivingViewForBothPartialAndCompleteScans() {
        var target = new PickupAssignmentReads.Target(receiving.actorId(), station, request,
                new Ref(handoff.assignment().id(), handoff.assignment().version()), ref(), proof.proofId());
        var observed = new java.util.ArrayList<StationScan>();
        for (var scan : scans) {
            var label = scan.parcel().equals(a) ? "scan-A" : "scan-B";
            var input = new PickupReceivingCommands.Scan(randomUUID(), target, scan.parcel(), label);
            assertEquals(SCAN_MATCH, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                    () -> new DispatchFacts(selected, handoff, proof, held, List.of()), input));
            observed.add(scan);
            assertEquals(observed.size() == 1 ? MISSING_SCAN : EXACT_SET, review(observed));
        }
        assertEquals(2, orders.rawChecks);
        assertEquals(3, orders.scanned);
    }

    @Test void verifiesStoredDigestsInTheReceivingViewForBothPartialAndCompleteScans() {
        assertEquals(MISSING_SCAN, review(List.of(scans.getLast())));
        assertEquals(1, orders.scanned);
        assertEquals(EXACT_SET, review(scans.reversed()));
        assertEquals(3, orders.scanned);
        assertFalse(scans.getFirst().toString().contains(LEFT));
    }

    @Test void neitherSwappedNorMissingNorNormalizedLabelsCanConfirm() {
        var first = scans.getFirst();
        for (var code : List.of(RIGHT, "0".repeat(64))) {
            var wrong = new StationScan(first.id(), receiving, a, first.observedAt(), code);
            assertEquals(UNEXPECTED_SCAN, review(List.of(wrong, scans.getLast())));
            assertEquals(UNEXPECTED_SCAN, review(List.of(wrong)));
        }
        for (var code : List.of("scan-A", " scan-A", "scan-A ", "scan-a", LEFT.toUpperCase(java.util.Locale.ROOT)))
            assertEquals(SOURCE_UNAVAILABLE, review(List.of(new StationScan(first.id(), receiving, a, first.observedAt(), code))));
        var historical = new StationScan(first.id(), receiving, a, first.observedAt());
        assertEquals(SOURCE_UNAVAILABLE, review(List.of(historical, scans.getLast())));
        assertEquals(SOURCE_UNAVAILABLE, review(List.of(new StationScan(first.id(), receiving, a, first.observedAt(), " "))));
    }

    @Test void oldProviderAndRevocationDuringScanFailClosedWithoutDisclosingForeignCodes() {
        orders.unavailable = true;
        assertThrows(IllegalStateException.class, () -> review(scans));
        var foreign = new Receiving(receiving.proofId(), station.id(), randomUUID());
        assertEquals(UNEXPECTED_SCAN, review(List.of(new StationScan(randomUUID(), foreign, a, start, LEFT))));
        assertEquals(0, orders.scanned);
        orders.unavailable = false;
        orders.invalidateAfterScan = true;
        assertThrows(IllegalStateException.class, () -> review(scans));
        assertEquals(1, orders.scanned);
    }

    @Test void readsCommittedPickupInsideTheReceivingCallbackAfterSlotEnd() {
        assertEquals(EXACT_SET, PickupReceivingReview.check(orders, access, transaction, request, receiving, () -> {
            assertTrue(orders.inside);
            return facts;
        }));
        assertFalse(orders.inside);
        assertEquals(SOURCE_UNAVAILABLE, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> new DispatchFacts(selected, handoff, null, held, scans)));
    }

    @Test void blocksMissingCancelledStaleAndForeignSourcesBeforeReadingDispatch() {
        for (var reason : Unavailable.values()) {
            orders.source = reason;
            assertEquals(SOURCE_UNAVAILABLE, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                    () -> fail("Dispatch read for unavailable request")));
        }
        orders.source = new Cancelled(request);
        assertEquals(STALE_PICKUP, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> fail("Dispatch read for cancelled request")));
        orders.source = new Current(new Snapshot(next(request), booking, coverage, station, slot, selected.parcels()),
                booking, selected.parcels());
        assertEquals(STALE_PICKUP, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> fail("Dispatch read for stale request")));
        orders.source = new Current(new Snapshot(request, booking, coverage, ref(), slot, selected.parcels()),
                booking, selected.parcels());
        assertEquals(DIFFERENT_STATION, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> fail("Dispatch read for foreign station")));
    }

    @Test void comparesEntireBookingAndVersionedSelectionEvenWithTheSameShipment() {
        var items = selected.parcels();
        var quote = new Booking(booking.preparation(), randomUUID(), booking.shipmentId());
        var prepared = new Booking(next(booking.preparation()), booking.quoteId(), booking.shipmentId());
        var changedSlot = new Slot(next(slot.ref()), slot.start(), slot.end(), slot.zone());
        for (var changed : List.of(
                new Snapshot(request, quote, coverage, station, slot, items),
                new Snapshot(request, prepared, coverage, station, slot, items),
                new Snapshot(request, booking, next(coverage), station, slot, items),
                new Snapshot(request, booking, coverage, next(station), slot, items),
                new Snapshot(request, booking, coverage, station, changedSlot, items),
                new Snapshot(request, booking, coverage, station, slot, List.of(a)))) {
            assertEquals(STALE_PICKUP, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                    () -> new DispatchFacts(changed, handoff, proof, held, scans)));
        }
    }

    @Test void cannotUseAnotherRequestEvenWhenAssignmentAndProofAgree() {
        var other = new Handoff(new Revision(randomUUID(), 1), handoff.assignment(), booking.shipmentId(), courier, station.id());
        var replaced = new Collected(proof.proofId(), other, held);
        assertEquals(STALE_PICKUP, PickupReceivingReview.check(orders, access, transaction, request, receiving,
                () -> new DispatchFacts(selected, other, replaced, held, scans)));
    }

    @Test void rechecksBothTheLiveViewAndAdmissionAfterInspectingScans() {
        assertThrows(IllegalStateException.class, () -> PickupReceivingReview.check(orders, access, transaction,
                request, receiving, () -> { orders.valid = false; return facts; }));
        orders.valid = true;
        assertThrows(IllegalStateException.class, () -> PickupReceivingReview.check(orders, access, transaction,
                request, receiving, () -> { admitted = false; return facts; }));
        assertThrows(IllegalStateException.class, () -> PickupReceivingReview.check(orders, access, transaction,
                request, receiving, () -> fail("Dispatch read after revoke")));
    }
}
