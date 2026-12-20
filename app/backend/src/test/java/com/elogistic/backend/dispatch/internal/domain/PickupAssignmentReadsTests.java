package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.PickupRequestReads.Booking;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.*;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands.*;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Confirmed;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Tracking;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Recovered;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery.Scanned;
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
        return new StationScan(randomUUID(), new Receiving(collected.proofId(), station.id(), actor), parcel, now.plusSeconds(3600), booked.parcels().getFirst().equals(parcel) ? PickupOrdersFixture.LEFT : PickupOrdersFixture.RIGHT);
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
        public Dispatch read(Ref key, Snapshot locked) {
            assertNotNull(locked);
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
        assertEquals(8, source.checks);
        assertEquals(7, orders.checks);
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

    private final StationScan left = scan(a), right = scan(b);
    private final Command command = new Command(randomUUID(), target, List.of(left.id(), right.id()));
    private final Receipt receipt = new Receipt(randomUUID(), randomUUID(), left.receiving(), active,
            now.plusSeconds(3610), List.of(new ReceivedItem(right.id(), b, 1, 2), new ReceivedItem(left.id(), a, 1, 2)));
    private final Tracking tracking = new Tracking(randomUUID(), shipment, "SIM-DROP-A1", actor, "TEST", receipt.confirmedAt());
    private final Confirmed saved = new Confirmed(command.key(), target, receipt, tracking);

    private final class Ledger implements Store {
        final Issued dispatch = new Issued();
        Lookup prior = Absent.VERIFIED;
        List<StationScan> scans = List.of(right, left);
        Recovered response = saved;
        int writes, scanReads, appends;
        boolean replayedAtSubmit;
        TrackingWriter writer = (resource, event, parcels) -> {
            assertSame(transaction, resource);
            assertEquals(tracking, event);
            assertEquals(booked.parcels(), parcels);
            assertThrows(UnsupportedOperationException.class, parcels::clear);
            appends++;
        };
        public Lookup lookup() { return prior; }
        public List<StationScan> lockedScans() {
            assertEquals(1, dispatch.reads);
            scanReads++;
            return scans;
        }
        public Submission submit() {
            writes++;
            prior = new Recorded(response);
            return new Submission(response, replayedAtSubmit);
        }
        Scanned scanOne(Scan selected) {
            return PickupReceivingCommands.scan(selected, this, orders, orders, dispatch, transaction);
        }
        Confirmed run(Command selected) {
            return PickupReceivingCommands.confirm(selected, this, writer, orders, orders, dispatch, transaction);
        }
    }

    private String originalLabel(Binding parcel) {
        return booked.parcels().getFirst().equals(parcel) ? "scan-A" : "scan-B";
    }
    private final Scan pending = new Scan(randomUUID(), target, a, originalLabel(a));
    private final Scanned observed = new Scanned(pending.key(), target, left.id(), a, left.observedAt());

    private final class ConfirmationAccess implements PilotHandling.PickupConfirmation {
        UUID admitted = actor, requestId = randomUUID();
        String stationCode = tracking.stationCode();
        boolean revoked;
        int checked;
        public UUID actorId() { return admitted; }
        public UUID requestId() { return requestId; }
        public String stationCode() { return stationCode; }
        public void requireCurrent() { if (revoked) throw new IllegalStateException("REVOKED"); }
        public void requireCurrent(Object resource, PickupRequestReads.Purpose purpose, Ref selected, UUID site) {
            assertSame(transaction, resource);
            assertEquals(PickupRequestReads.Purpose.RECEIVING, purpose);
            assertEquals(request, selected);
            assertEquals(station.id(), site);
            checked++;
        }
    }

    @Test void ordersReceivesTheLockedRequestStationAndExactReceiptOnce() {
        var handling = org.mockito.Mockito.mock(PilotHandling.class);
        var access = new ConfirmationAccess();
        var ledger = new Ledger();
        ledger.writer = TrackingWriter.orders(handling, access, access.requestId, target);
        assertEquals(saved, ledger.run(command));
        var event = new PilotHandling.PickupStationEvent(request, station, tracking.eventId(), shipment,
                tracking.stationCode(), actor, "TEST", receipt.confirmedAt(), booked.parcels());
        event.requireExact(booked, "TEST", actor, tracking.stationCode());
        org.mockito.Mockito.verify(handling).acceptPickup(transaction, access, event);
        assertEquals(2, access.checked);
        var retry = new Ledger();
        retry.writer = ledger.writer;
        retry.replayedAtSubmit = true;
        assertEquals(saved, retry.run(command));
        org.mockito.Mockito.verifyNoMoreInteractions(handling);
    }

    @Test void ordersWriterDeniesChangedActorRequestStationAndRevocationDuringAppend() {
        var handling = org.mockito.Mockito.mock(PilotHandling.class);
        var access = new ConfirmationAccess();
        var writer = TrackingWriter.orders(handling, access, access.requestId, target);
        var original = access.requestId;
        access.requestId = randomUUID();
        assertThrows(IllegalStateException.class, () -> writer.append(transaction, tracking, booked.parcels()));
        access.requestId = original;
        access.admitted = courier;
        assertThrows(IllegalStateException.class, () -> writer.append(transaction, tracking, booked.parcels()));
        access.admitted = actor;
        access.stationCode = "OTHER";
        assertThrows(IllegalStateException.class, () -> writer.append(transaction, tracking, booked.parcels()));
        org.mockito.Mockito.verifyNoInteractions(handling);
        access.stationCode = tracking.stationCode();
        org.mockito.Mockito.doAnswer(invocation -> {
            access.revoked = true;
            return null;
        }).when(handling).acceptPickup(org.mockito.Mockito.same(transaction), org.mockito.Mockito.same(access),
                org.mockito.Mockito.any(PilotHandling.PickupStationEvent.class));
        assertThrows(IllegalStateException.class, () -> writer.append(transaction, tracking, booked.parcels()));
        assertTrue(access.revoked);
    }

    @Test void onlyFreshConfirmationAppendsOneExactTrackingSetOnTheOriginalTransaction() {
        var ledger = new Ledger();
        assertEquals(saved, ledger.run(command));
        assertEquals(1, ledger.appends);
        ledger.writer = null;
        assertEquals(saved, ledger.run(command));
        assertEquals(1, ledger.appends);
        assertEquals(1, ledger.writes);
        var concurrent = new Ledger();
        concurrent.replayedAtSubmit = true;
        assertEquals(saved, concurrent.run(command));
        assertEquals(1, concurrent.writes);
        assertEquals(0, concurrent.appends);
        var scan = new Ledger();
        scan.response = observed;
        assertEquals(observed, scan.scanOne(pending));
        assertEquals(0, scan.appends);
    }

    @Test void noTrackingAppendBeforeValidatedReceiptAndNoFallbackOnWriterFailure() {
        var missing = new Ledger();
        missing.writer = null;
        assertThrows(IllegalStateException.class, () -> missing.run(command));
        assertEquals(0, missing.writes);
        var other = new Ledger();
        other.response = new Confirmed(command.key(), target, receipt,
                new Tracking(randomUUID(), randomUUID(), tracking.stationCode(), actor, "TEST", receipt.confirmedAt()));
        assertThrows(IllegalStateException.class, () -> other.run(command));
        assertEquals(0, other.appends);
        var failed = new Ledger();
        failed.writer = (tx, event, rows) -> { failed.appends++; throw new IllegalStateException("ORDERS_DENIED"); };
        assertEquals("ORDERS_DENIED", assertThrows(IllegalStateException.class, () -> failed.run(command)).getMessage());
        assertEquals(1, failed.writes);
        assertEquals(1, failed.appends);
    }

    @Test void reloadChecksStoredDigestsForEveryParcelBeforeSubmittingTheReceipt() {
        var ledger = new Ledger();
        assertEquals(saved, ledger.run(command));
        assertEquals(2, orders.digestChecks);
        assertEquals(1, ledger.writes);
        assertEquals(saved, ledger.run(command));
        assertEquals(2, orders.digestChecks);
        assertEquals(1, ledger.writes);
    }

    @Test void substitutedOrMalformedStoredLabelCannotConfirmEvenWithTheOriginalScanIds() {
        for (var digest : List.of(right.labelSha256(), left.labelSha256().toUpperCase(java.util.Locale.ROOT),
                left.labelSha256() + " ", originalLabel(a), "0".repeat(64))) {
            var ledger = new Ledger();
            var changed = new StationScan(left.id(), left.receiving(), a, left.observedAt(), digest);
            ledger.scans = List.of(right, changed);
            assertThrows(IllegalStateException.class, () -> ledger.run(command));
            assertEquals(0, ledger.writes);
        }
    }

    @Test void unavailableRecordedLabelProviderCannotFallBackToRawScanAdmission() {
        var ledger = new Ledger();
        orders.unavailableDigest = true;
        assertThrows(IllegalStateException.class, () -> ledger.run(command));
        assertEquals(0, ledger.writes);
        assertEquals(0, orders.digestChecks);
        ledger.response = observed;
        assertEquals(observed, ledger.scanOne(pending));
    }

    @Test void singleScanBindsOnlyTheObservedParcelAndReplayDoesNotMoveCustody() {
        var ledger = new Ledger();
        ledger.response = observed;
        assertEquals(observed, ledger.scanOne(pending));
        ledger.dispatch.snapshot = null;
        assertEquals(observed, ledger.scanOne(pending));
        assertEquals(1, ledger.dispatch.reads);
        assertEquals(1, ledger.writes);
        assertEquals(0, ledger.scanReads);
        assertThrows(IllegalStateException.class, () -> ledger.run(command));
        assertEquals(1, ledger.writes);
    }

    @Test void distinguishDeterminateScanErrorsFromUnavailableEvidenceBeforeWriting() {
        var ledger = new Ledger();
        var bad = new Scan(pending.key(), target, a, originalLabel(b));
        assertEquals("UNEXPECTED_SCAN", assertThrows(IllegalStateException.class, () -> ledger.scanOne(bad)).getMessage());
        var partial = new Ledger();
        partial.scans = List.of(left);
        assertEquals("MISSING_SCAN", assertThrows(IllegalStateException.class, () -> partial.run(command)).getMessage());
        var unknown = new Ledger();
        unknown.scans = null;
        assertEquals("PICKUP_COMMAND_UNAVAILABLE", assertThrows(IllegalStateException.class,
                () -> unknown.run(command)).getMessage());
        assertEquals(0, ledger.writes + partial.writes + unknown.writes);
    }

    @Test void differentLabelOrUnbookedParcelCannotBeAcceptedAsASingleScan() {
        var ledger = new Ledger();
        ledger.response = observed;
        for (var invalid : List.of(new Scan(pending.key(), target, a, originalLabel(b)),
                new Scan(pending.key(), target, b, originalLabel(a)),
                new Scan(pending.key(), target, new Binding(a.parcelId(), randomUUID()), originalLabel(a)),
                new Scan(pending.key(), target, a, originalLabel(a) + " ")))
            assertThrows(IllegalStateException.class, () -> ledger.scanOne(invalid));
        assertEquals(0, ledger.writes);
        assertThrows(IllegalArgumentException.class, () -> new Scan(randomUUID(), target, a, " "));
        assertFalse(pending.toString().contains(originalLabel(a)));
    }

    @Test void freshObservationRequiresTheOriginalCommittedAttemptAndCurrentCourier() {
        for (var invalid : List.of(new Dispatch(active, null, held),
                new Dispatch(active, new Proof(next(attempt), now, booked, collected), held),
                new Dispatch(active, proof, List.of(held.getFirst())),
                new Dispatch(active, proof, List.of(held.getFirst(), new Held(b, courier, 2))))) {
            var ledger = new Ledger();
            ledger.dispatch.snapshot = invalid;
            assertThrows(IllegalStateException.class, () -> ledger.scanOne(pending));
            assertEquals(0, ledger.writes);
        }
        var revoked = new Ledger();
        revoked.dispatch.revokedDuringRead = true;
        assertThrows(IllegalStateException.class, () -> revoked.scanOne(pending));
        assertEquals(0, revoked.writes);
        var missing = new Ledger();
        missing.prior = null;
        assertThrows(IllegalStateException.class, () -> missing.scanOne(pending));
        assertEquals(0, missing.dispatch.reads);
        assertEquals(0, missing.writes);
    }

    @Test void unexpectedResultCannotStandInForTheServerIssuedObservation() {
        for (var wrong : List.of(saved, new Scanned(randomUUID(), target, left.id(), a, now),
                new Scanned(pending.key(), target, left.id(), b, now),
                new Scanned(pending.key(), target, left.id(), a, now.minusSeconds(1)),
                new Scanned(pending.key(), target, new UUID(0, 0), a, now))) {
            var ledger = new Ledger();
            ledger.response = wrong;
            assertThrows(IllegalStateException.class, () -> ledger.scanOne(pending));
            assertEquals(1, ledger.writes);
        }
    }

    @Test void replayReadsTheOriginalSelectionWithoutRequiringCourierPossessionOrWritingAgain() {
        var ledger = new Ledger();
        assertEquals(saved, ledger.run(command));
        ledger.dispatch.snapshot = null;
        orders.revoke = true; // No second Orders read on a *Station-authorized* historical replay.
        assertEquals(saved, ledger.run(new Command(command.key(), target, List.of(right.id(), left.id()))));
        assertThrows(IllegalStateException.class, () -> ledger.run(
                new Command(command.key(), target, List.of(left.id(), randomUUID()))));
        assertEquals(1, ledger.dispatch.reads);
        assertEquals(1, ledger.writes);
        assertEquals(1, ledger.scanReads);
    }

    @Test void unknownCommandHistoryAndReplacedInputsCannotFallThroughToNewReceipt() {
        var ledger = new Ledger();
        ledger.prior = null;
        assertThrows(IllegalStateException.class, () -> ledger.run(command));
        ledger.prior = new Recorded(saved);
        var different = new Target(actor, station, request, assignment, next(attempt), collected.proofId());
        assertThrows(IllegalStateException.class, () -> ledger.run(new Command(command.key(), different, command.scanIds())));
        assertThrows(IllegalStateException.class, () -> ledger.run(new Command(randomUUID(), target, command.scanIds())));
        assertThrows(IllegalArgumentException.class, () -> new Command(command.key(), target, List.of(left.id(), left.id())));
        assertThrows(IllegalArgumentException.class, () -> new Command(command.key(), target, List.of()));
        assertEquals(0, ledger.dispatch.reads);
        assertEquals(0, ledger.writes);
    }

    @Test void partialChangedAndRevokedObservationsStopBeforeAnyWrite() {
        for (var rows : List.of(List.of(left), List.of(left, scan(b)), List.of(left, left))) {
            var ledger = new Ledger();
            ledger.scans = rows;
            assertThrows(IllegalStateException.class, () -> ledger.run(command));
            assertEquals(0, ledger.writes);
        }
        var changed = new Ledger();
        var replaced = new Proof(next(attempt), now, booked, collected);
        changed.dispatch.snapshot = new Dispatch(active, replaced, held);
        assertThrows(IllegalStateException.class, () -> changed.run(command));
        assertEquals(0, changed.scanReads);
        assertEquals(0, changed.writes);

        var ledger = new Ledger();
        ledger.dispatch.revokedDuringRead = true;
        assertThrows(IllegalStateException.class, () -> ledger.run(command));
        assertEquals(0, ledger.scanReads);
        assertEquals(0, ledger.writes);
    }

    @Test void receiptMustMatchIndividualScansAndVerifiedHolderVersions() {
        var ledger = new Ledger();
        var swapped = new Receipt(receipt.id(), receipt.movementId(), left.receiving(), active, receipt.confirmedAt(),
                List.of(new ReceivedItem(right.id(), a, 1, 2), new ReceivedItem(left.id(), b, 1, 2)));
        ledger.response = new Confirmed(command.key(), target, swapped, tracking);
        assertThrows(IllegalStateException.class, () -> ledger.run(command));
        assertEquals(1, ledger.writes);

        var jumped = new Receipt(receipt.id(), receipt.movementId(), left.receiving(), active, receipt.confirmedAt(),
                List.of(new ReceivedItem(right.id(), b, 1, 3), new ReceivedItem(left.id(), a, 1, 2)));
        var another = new Ledger();
        another.response = new Confirmed(command.key(), target, jumped, tracking);
        assertThrows(IllegalStateException.class, () -> another.run(command));
        assertEquals(1, another.writes);
    }
}
