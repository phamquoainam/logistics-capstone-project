package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.StationHandback.Result.*;
import static com.elogistic.backend.dispatch.internal.domain.StationHandback.compare;
import static java.util.UUID.randomUUID;
import static com.elogistic.backend.dispatch.internal.domain.StationHandback.matchesReceipt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StationHandbackTests {
    private final UUID station = randomUUID(), courier = randomUUID(), clerk = randomUUID(), shipment = randomUUID();
    private final UUID movement = randomUUID(), handback = randomUUID(), confirmationId = randomUUID();
    private final Instant now = Instant.parse("2026-12-16T01:00:00Z");
    private final ActiveAssignment active = new ActiveAssignment(randomUUID(), courier, station, 3);
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final Expected failed = new Expected(new Item(b, 6), movement, randomUUID(), 2, active);
    private final Request request = request(List.of(failed));
    private final Confirmation confirmation = new Confirmation(confirmationId, request, courier, now);
    private final ParcelFact pending = new ParcelFact(b, new Present<>(active), new None<>());
    private final Current held = new Current(pending, courier, movement, failed.released());
    private final Scan scan = new Scan(randomUUID(), confirmationId, station, clerk, b, now, "b".repeat(64));

    private Request request(List<Expected> items) {
        return new Request(handback, 1, station, shipment, courier, items);
    }

    @Test void aPendingParcelIsNeverAnExactReceiptEvenWhenItWouldCompleteTheLoad() {
        var other = new Expected(new Item(a, 6), movement, randomUUID(), 1, active);
        var both = request(List.of(failed, other));
        var confirmed = new Confirmation(confirmationId, both, courier, now);
        var sibling = new Current(new ParcelFact(a, new Present<>(active), new None<>()), courier, movement, other.released());
        var holders = List.of(held, sibling);
        assertEquals(SCAN_CANDIDATE, StationHandback.inspectNext(station, clerk, both, confirmed, holders, List.of(), now, b));
        assertEquals(SCAN_CANDIDATE, StationHandback.inspectNext(station, clerk, both, confirmed, holders, List.of(scan), now, a));
        assertEquals(SCAN_MISMATCH, compare(station, clerk, both, confirmed, holders, List.of(scan), now));
        assertEquals(SCAN_MISMATCH, StationHandback.inspectNext(station, clerk, both, confirmed, holders, List.of(scan), now, b));
        assertEquals(SCAN_MISMATCH, StationHandback.inspectNext(station, clerk, both, confirmed, holders, List.of(scan, scan), now, a));
        assertEquals(UNAVAILABLE, StationHandback.inspectNext(station, clerk, both, confirmed, List.of(held), List.of(), now, b));
        assertEquals(UNAVAILABLE, StationHandback.inspectNext(station, clerk, both, confirmed, holders, List.of(), now.minusNanos(1), a));
    }

    @Test void onlyTheDesignatedFailedParcelCanComeBackFromAMixedLoad() {
        var delivered = new ParcelFact(a, new Present<>(active), new Present<>(new Delivered(randomUUID(), randomUUID(), now)));
        var sibling = new Current(delivered, courier, movement, new Item(a, 6));
        assertEquals(EXACT_SET, compare(station, clerk, request, confirmation, List.of(held), List.of(scan), now));
        assertEquals(DELIVERY_CONFLICT, compare(station, clerk, request, confirmation, List.of(sibling, held), List.of(scan), now));
        assertEquals(SCAN_MISMATCH, compare(station, clerk, request, confirmation, List.of(held),
                List.of(scan, new Scan(randomUUID(), confirmationId, station, clerk, a, now, "a".repeat(64))), now));
        assertEquals(UNAVAILABLE, compare(station, clerk, request, null, List.of(held), List.of(scan), now));
    }

    @Test void deniesStaleAttemptChangedRequestAndWrongParticipants() {
        var changed = new Expected(failed.released(), movement, failed.failedAttemptId(), 3, active);
        for (var current : List.of(request(List.of(changed)),
                new Request(handback, 2, station, shipment, courier, request.items()),
                new Request(randomUUID(), 1, station, shipment, courier, request.items()))) {
            assertEquals(STALE_CONFIRMATION, compare(station, clerk, current, confirmation, List.of(held), List.of(scan), now));
        }
        assertEquals(WRONG_STATION, compare(randomUUID(), clerk, request, confirmation, List.of(held), List.of(scan), now));
        assertEquals(STALE_CONFIRMATION, compare(station, courier, request, confirmation, List.of(held), List.of(scan), now));
        assertEquals(STALE_CONFIRMATION, compare(station, clerk, request,
                new Confirmation(confirmationId, request, randomUUID(), now), List.of(held), List.of(scan), now));
    }

    @Test void requiresExplicitActiveAssignmentAndVerifiedTerminalAbsence() {
        assertEquals(UNAVAILABLE, compare(station, clerk, request, confirmation, List.of(), List.of(scan), now));
        assertEquals(UNAVAILABLE, compare(station, clerk, request, confirmation,
                List.of(new Current(null, courier, movement, failed.released())), List.of(scan), now));
        for (var fact : List.of(new ParcelFact(b, new None<>(), new None<>()),
                new ParcelFact(b, new Present<>(new ActiveAssignment(active.id(), courier, station, 4)), new None<>()),
                new ParcelFact(b, new Present<>(active), new Present<>(new Delivered(randomUUID(), randomUUID(), now))))) {
            assertEquals(DELIVERY_CONFLICT, compare(station, clerk, request, confirmation,
                    List.of(new Current(fact, courier, movement, failed.released())), List.of(scan), now));
        }
    }

    @Test void rejectsAnotherHolderOrLaterReleaseToTheSameCourier() {
        for (var changed : List.of(new Current(pending, randomUUID(), movement, failed.released()),
                new Current(pending, courier, randomUUID(), failed.released()),
                new Current(pending, courier, movement, new Item(b, 8)),
                new Current(pending, courier, movement, new Item(a, 6)))) {
            assertEquals(CUSTODY_CHANGED, compare(station, clerk, request, confirmation, List.of(changed), List.of(scan), now));
        }
    }

    @Test void rejectsScansFromAnotherConfirmationClerkOrStationAndMissingOrRepeatedScans() {
        assertEquals(SCAN_MISMATCH, compare(station, clerk, request, confirmation, List.of(held), List.of(), now));
        assertEquals(SCAN_MISMATCH, compare(station, clerk, request, confirmation, List.of(held), List.of(scan, scan), now));
        for (var other : List.of(new Scan(scan.id(), randomUUID(), station, clerk, b, now, "b".repeat(64)),
                new Scan(scan.id(), confirmationId, randomUUID(), clerk, b, now, "b".repeat(64)),
                new Scan(scan.id(), confirmationId, station, randomUUID(), b, now, "b".repeat(64)))) {
            assertEquals(SCAN_MISMATCH, compare(station, clerk, request, confirmation, List.of(held), List.of(other), now));
        }
    }

    @Test void checksEachFailedItemWithoutDependingOnScanOrder() {
        var other = new Expected(new Item(a, 6), movement, randomUUID(), 1, active);
        var both = request(List.of(failed, other));
        var confirmed = new Confirmation(confirmationId, request(List.of(other, failed)), courier, now);
        var observed = new Current(new ParcelFact(a, new Present<>(active), new None<>()), courier, movement, other.released());
        var scans = List.of(new Scan(randomUUID(), confirmationId, station, clerk, a, now, "a".repeat(64)), scan);
        assertEquals(EXACT_SET, compare(station, clerk, both, confirmed, List.of(held, observed), scans, now));
        assertEquals(UNAVAILABLE, compare(station, clerk, both, confirmed, List.of(held), scans, now));
        assertEquals(DELIVERY_CONFLICT, compare(station, clerk, both, confirmed, List.of(held, held), scans, now));
        assertEquals(SCAN_MISMATCH, compare(station, clerk, both, confirmed, List.of(held, observed),
                List.of(scan, new Scan(scan.id(), confirmationId, station, clerk, a, now, "a".repeat(64))), now));
        assertThrows(IllegalArgumentException.class, () -> request(List.of(failed, failed)));
        assertThrows(IllegalArgumentException.class, () -> new Request(handback, 1, randomUUID(), shipment, courier, List.of(failed)));
    }

    private final UUID command = randomUUID(), inbound = randomUUID();
    private final Received received = new Received(scan.id(), b, 6, 7);

    private Receipt receipt(Confirmation confirmed, UUID movementId, Received... rows) {
        return new Receipt(randomUUID(), command, movementId, clerk, confirmed, now.plusSeconds(1), List.of(rows));
    }

    @Test void recoveryChecksOriginalKeyParticipantsAndConfirmationWithoutRequiringCurrentPossession() {
        var saved = receipt(confirmation, inbound, received);
        var scans = List.of(scan);
        assertTrue(matchesReceipt(station, clerk, command, confirmation, scans, saved));
        assertFalse(matchesReceipt(station, clerk, randomUUID(), confirmation, scans, saved));
        assertFalse(matchesReceipt(randomUUID(), clerk, command, confirmation, scans, saved));
        assertFalse(matchesReceipt(station, randomUUID(), command, confirmation, scans, saved));
        var updated = new Request(handback, 2, station, shipment, courier, request.items());
        var replacement = new Confirmation(confirmationId, updated, courier, now);
        assertFalse(matchesReceipt(station, clerk, command, replacement, scans, saved));
        var late = new Scan(scan.id(), confirmationId, station, clerk, b, saved.confirmedAt().plusNanos(1), "b".repeat(64));
        assertFalse(matchesReceipt(station, clerk, command, confirmation, List.of(late), saved));
    }

    @Test void aReceiptCannotDoubleAsItsOwnCustodyMovement() {
        var invalid = new Receipt(inbound, command, inbound, clerk, confirmation, now.plusSeconds(1), List.of(received));
        assertFalse(matchesReceipt(station, clerk, command, confirmation, List.of(scan), invalid));
    }

    @Test void historicalMovementMustBeNewAndIncrementEachReleasedVersionOnce() {
        for (var invalid : List.of(receipt(confirmation, movement, received),
                receipt(confirmation, inbound), receipt(confirmation, inbound, received, received),
                receipt(confirmation, inbound, new Received(scan.id(), b, 5, 6)),
                receipt(confirmation, inbound, new Received(scan.id(), b, 6, 8)),
                receipt(confirmation, inbound, new Received(scan.id(), a, 6, 7)))) {
            assertFalse(matchesReceipt(station, clerk, command, confirmation, List.of(scan), invalid));
        }
    }

    @Test void equalParcelAndScanSetsCannotHideSwappedBindingsOrDuplicatedRows() {
        var other = new Expected(new Item(a, 6), movement, randomUUID(), 1, active);
        var both = new Confirmation(confirmationId, request(List.of(other, failed)), courier, now);
        var second = new Scan(randomUUID(), confirmationId, station, clerk, a, now, "a".repeat(64));
        var scans = List.of(scan, second);
        var row = new Received(second.id(), a, 6, 7);
        assertTrue(matchesReceipt(station, clerk, command, both, scans, receipt(both, inbound, row, received)));
        assertFalse(matchesReceipt(station, clerk, command, both, scans, receipt(both, inbound, row, row)));
        assertFalse(matchesReceipt(station, clerk, command, both, scans, receipt(both, inbound,
                new Received(scan.id(), a, 6, 7), new Received(second.id(), b, 6, 7))));
    }
}
