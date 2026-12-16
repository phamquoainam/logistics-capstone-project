package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result.*;
import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.compare;
import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.forConfirmation;
import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.matchesReceipt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PickupInboundReconciliationTests {
    private final UUID shipment = UUID.randomUUID(), courier = UUID.randomUUID(), station = UUID.randomUUID();
    private final Revision request = new Revision(UUID.randomUUID(), 2);
    private final Revision assignment = new Revision(UUID.randomUUID(), 1);
    private final Handoff current = new Handoff(request, assignment, shipment, courier, station);
    private final Binding a = new Binding(UUID.randomUUID(), shipment), b = new Binding(UUID.randomUUID(), shipment);
    private final List<Binding> booked = List.of(a, b);
    private final Held first = new Held(a, courier, 1), second = new Held(b, courier, 1);
    private final List<Held> holders = List.of(first, second);
    private final Collected proof = new Collected(UUID.randomUUID(), current, holders);

    private final UUID clerk = UUID.randomUUID();
    private final Receiving receiving = new Receiving(proof.proofId(), station, clerk);
    private final Instant at = Instant.parse("2026-12-16T02:00:00Z");
    private final StationScan scanA = new StationScan(UUID.randomUUID(), receiving, a, at);
    private final StationScan scanB = new StationScan(UUID.randomUUID(), receiving, b, at);
    private final List<StationScan> scans = List.of(scanA, scanB);
    private final ReceivedItem itemA = new ReceivedItem(scanA.id(), a, 1, 2);
    private final ReceivedItem itemB = new ReceivedItem(scanB.id(), b, 1, 2);

    @Test void rejectsMixedProofStationOrClerkEvenWhenBothBarcodesMatch() {
        for (var other : List.of(new Receiving(UUID.randomUUID(), station, clerk),
                new Receiving(proof.proofId(), UUID.randomUUID(), clerk),
                new Receiving(proof.proofId(), station, UUID.randomUUID()))) {
            var mixed = List.of(scanA, new StationScan(scanB.id(), other, b, at));
            assertEquals(UNEXPECTED_SCAN, forConfirmation(receiving, current, booked, proof, holders, mixed));
        }
        var replacement = new Collected(UUID.randomUUID(), current, holders);
        assertEquals(STALE_PICKUP, forConfirmation(receiving, current, booked, replacement, holders, scans));
        assertEquals(SOURCE_UNAVAILABLE, forConfirmation(receiving, current, booked, null, holders, scans));
    }

    @Test void requiresDistinctPersistedScansAndCurrentFirstLegCustody() {
        assertEquals(EXACT_SET, forConfirmation(receiving, current, booked, proof, holders, scans.reversed()));
        assertEquals(SOURCE_UNAVAILABLE, forConfirmation(receiving, current, booked, proof, null, scans));
        assertEquals(MISSING_SCAN, forConfirmation(receiving, current, booked, proof, holders, List.of(scanA)));
        assertEquals(DUPLICATE_SCAN, forConfirmation(receiving, current, booked, proof, holders,
                List.of(scanA, new StationScan(scanA.id(), receiving, b, at))));
        assertEquals(DUPLICATE_SCAN, forConfirmation(receiving, current, booked, proof, holders,
                List.of(scanA, new StationScan(scanB.id(), receiving, a, at))));
        assertEquals(SOURCE_UNAVAILABLE, forConfirmation(receiving, current, booked, proof, holders,
                List.of(scanA, new StationScan(scanB.id(), receiving, b, null))));
        var later = List.of(first, new Held(b, courier, 3));
        assertEquals(CUSTODY_MISMATCH, forConfirmation(receiving, current, booked, proof, later, scans));
        assertEquals(CUSTODY_MISMATCH, forConfirmation(receiving, current, booked,
                new Collected(proof.proofId(), current, later), later, scans));
    }

    private Receipt receipt(List<ReceivedItem> items) {
        return new Receipt(UUID.randomUUID(), UUID.randomUUID(), receiving, current, at.plusSeconds(1), items);
    }

    @Test void checksHistoricalReceiptAgainstOriginalFactsWithoutClaimingPresentCustody() {
        var receipt = receipt(List.of(itemB, itemA));
        assertTrue(matchesReceipt(receipt, receiving, proof, booked, scans));
        assertFalse(matchesReceipt(receipt, new Receiving(proof.proofId(), station, UUID.randomUUID()),
                proof, booked, scans));
        var newer = new Handoff(request, new Revision(assignment.id(), 2), shipment, courier, station);
        assertFalse(matchesReceipt(receipt, receiving, new Collected(proof.proofId(), newer, holders), booked, scans));
        assertFalse(matchesReceipt(receipt, receiving, proof, booked,
                List.of(scanA, new StationScan(scanB.id(), receiving, b, at.plusSeconds(2)))));
        assertFalse(matchesReceipt(new Receipt(receipt.id(), null, receiving, current, at, receipt.items()),
                receiving, proof, booked, scans));
    }

    @Test void rejectsPartialDuplicateSwappedOrInvalidReceiptMovements() {
        for (var invalid : List.of(List.of(itemA), List.of(itemB, itemB),
                List.of(new ReceivedItem(scanB.id(), a, 1, 2), new ReceivedItem(scanA.id(), b, 1, 2)),
                List.of(itemA, new ReceivedItem(scanB.id(), b, 2, 3)),
                List.of(itemA, new ReceivedItem(scanB.id(), b, 1, 3)),
                List.of(itemA, new ReceivedItem(UUID.randomUUID(), b, 1, 2)))) {
            assertFalse(matchesReceipt(receipt(invalid), receiving, proof, booked, scans));
        }
    }

    @Test void acceptsOnlyCompletePickupRegardlessOfScanAndHolderOrder() {
        assertEquals(EXACT_SET, compare(station, current, booked, proof, List.of(second, first), List.of(b, a)));
        assertEquals(MISSING_SCAN, compare(station, current, booked, proof, holders, List.of(a)));
        assertEquals(DUPLICATE_SCAN, compare(station, current, booked, proof, holders, List.of(a, a)));
        assertEquals(UNEXPECTED_SCAN, compare(station, current, booked, proof, holders,
                List.of(a, new Binding(b.parcelId(), UUID.randomUUID()))));
        assertEquals(UNEXPECTED_SCAN, compare(station, current, booked, proof, holders,
                List.of(a, b, new Binding(UUID.randomUUID(), shipment))));
    }

    @Test void aBookingOrPartialProofCannotSubstituteForCollectedParcels() {
        assertEquals(SOURCE_UNAVAILABLE, compare(station, current, booked, null, holders, booked));
        assertEquals(SOURCE_UNAVAILABLE, compare(station, current, List.of(), proof, holders, booked));
        assertEquals(SOURCE_UNAVAILABLE, compare(station, current, List.of(a, a), proof, holders, booked));
        assertEquals(SOURCE_UNAVAILABLE, compare(station, current, booked,
                new Collected(new UUID(0, 0), current, holders), holders, booked));
        for (var partial : List.of(List.of(first), List.of(first, first))) {
            assertEquals(STALE_PICKUP, compare(station, current, booked,
                    new Collected(proof.proofId(), current, partial), holders, booked));
        }
    }

    @Test void rejectsOtherStationAndSupersededRequestOrAssignment() {
        assertEquals(DIFFERENT_STATION, compare(UUID.randomUUID(), current, booked, proof, holders, booked));
        for (var changed : List.of(
                new Handoff(new Revision(request.id(), 3), assignment, shipment, courier, station),
                new Handoff(request, new Revision(assignment.id(), 2), shipment, courier, station),
                new Handoff(request, assignment, shipment, UUID.randomUUID(), station))) {
            assertEquals(STALE_PICKUP, compare(station, changed, booked, proof, holders, booked));
        }
    }

    @Test void detectsMissingDuplicateOrChangedHolderEvenWithCompleteScans() {
        assertEquals(SOURCE_UNAVAILABLE, compare(station, current, booked, proof, null, booked));
        for (var changed : List.of(List.of(first), List.of(first, first),
                List.of(first, new Held(b, UUID.randomUUID(), 2)),
                List.of(first, new Held(b, courier, 3)))) {
            assertEquals(CUSTODY_MISMATCH, compare(station, current, booked, proof, changed, booked));
        }
    }
}
