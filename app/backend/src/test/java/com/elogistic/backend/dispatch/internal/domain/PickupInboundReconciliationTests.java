package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result.*;
import static com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.compare;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PickupInboundReconciliationTests {
    private final UUID shipment = UUID.randomUUID(), courier = UUID.randomUUID(), station = UUID.randomUUID();
    private final Revision request = new Revision(UUID.randomUUID(), 2);
    private final Revision assignment = new Revision(UUID.randomUUID(), 1);
    private final Handoff current = new Handoff(request, assignment, shipment, courier, station);
    private final Binding a = new Binding(UUID.randomUUID(), shipment), b = new Binding(UUID.randomUUID(), shipment);
    private final List<Binding> booked = List.of(a, b);
    private final Held first = new Held(a, courier, 1), second = new Held(b, courier, 2);
    private final List<Held> holders = List.of(first, second);
    private final Collected proof = new Collected(UUID.randomUUID(), current, holders);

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
