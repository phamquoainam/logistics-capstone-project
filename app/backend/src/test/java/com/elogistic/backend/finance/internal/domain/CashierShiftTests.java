package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CashierShiftTests {
    private final Instant start = Instant.parse("2026-12-17T16:00:00Z"), end = start.plusSeconds(14400);
    private final UUID cashier = randomUUID(), station = randomUUID(), courier = randomUUID();
    private final Reference shift = ref(), assignment = ref();
    private final CashierShift active = new CashierShift(shift, assignment, station, cashier, start, end, true);
    private final Scope request = new Scope(ref(), shift, assignment, station, courier);

    @Test void inclusiveStartExclusiveEndAcrossBusinessMidnight() {
        active.requireSubmission(shift, assignment, station, courier, start);
        active.requireCount(request, cashier, Instant.parse("2026-12-17T17:00:00Z"));
        active.requireCount(request, cashier, end.minusNanos(1));
        for (var instant : List.of(start.minusNanos(1), end, end.plusSeconds(1))) {
            reject(() -> active.requireSubmission(shift, assignment, station, courier, instant));
            reject(() -> active.requireCount(request, cashier, instant));
        }
    }

    @Test void shiftAcceptsMultipleIndependentCouriersButNoSelfCounting() {
        active.requireCount(request, cashier, start);
        active.requireCount(new Scope(ref(), shift, assignment, station, randomUUID()), cashier, start);
        reject(() -> active.requireCount(request, courier, start));
        reject(() -> active.requireCount(request, randomUUID(), start));
        reject(() -> active.requireSubmission(shift, assignment, station, cashier, start));
        reject(() -> active.requireSubmission(shift, assignment, randomUUID(), courier, start));
    }

    @Test void closureOrNewAssignmentBeforeCommitInvalidatesEarlierReview() {
        active.requireCount(request, cashier, start);
        var closed = new CashierShift(shift, assignment, station, cashier, start, end, false);
        reject(() -> closed.requireSubmission(shift, assignment, station, courier, start));
        reject(() -> closed.requireCount(request, cashier, start));
        var replacement = new CashierShift(shift, new Reference(assignment.id(), 2), station, randomUUID(), start, end, true);
        reject(() -> replacement.requireCount(request, replacement.cashierId(), start));
        reject(() -> replacement.requireCount(request, cashier, start));
        reject(() -> active.requireSubmission(new Reference(shift.id(), 2), assignment, station, courier, start));
        reject(() -> active.requireSubmission(shift, null, station, courier, start));
    }

    @Test void concurrentCashierResponsibilitiesCannotOverlapAcrossStations() {
        for (var location : List.of(station, randomUUID())) {
            var overlap = new CashierShift(ref(), ref(), location, cashier, end.minusNanos(1), end.plusSeconds(30), true);
            reject(() -> active.requireNoConflict(List.of(overlap)));
            reject(() -> overlap.requireNoConflict(List.of(active)));
        }
        reject(() -> active.requireNoConflict(List.of(active)));
        reject(() -> active.requireNoConflict(List.of(new CashierShift(shift, ref(), station, randomUUID(), start, end, true))));
        active.requireNoConflict(List.of(new CashierShift(ref(), ref(), station, cashier, end, end.plusSeconds(20), true)));
        active.requireNoConflict(List.of(new CashierShift(ref(), ref(), station, randomUUID(), start, end, true)));
    }

    @Test void assignmentReservesResponsibilityButOnlyTheAssignedCashierCanOpen() {
        var manager = randomUUID();
        var planned = CashierShift.assign(shift.id(), assignment.id(), station, manager, cashier,
                start, end, start.minusSeconds(1), List.of());
        assertFalse(planned.open());
        reject(() -> planned.requireSubmission(shift, assignment, station, courier, start));
        reject(() -> planned.requireCount(request, cashier, start));
        reject(() -> CashierShift.assign(randomUUID(), randomUUID(), station, manager, cashier,
                start, end, start, List.of(planned)));
        reject(() -> CashierShift.assign(shift.id(), assignment.id(), station, cashier, cashier,
                start, end, start, List.of()));
        reject(() -> planned.openBy(shift, assignment, station, manager, start, List.of(manager)));
        reject(() -> planned.openBy(shift, assignment, station, cashier, start, List.of(manager, cashier)));
        reject(() -> planned.openBy(shift, assignment, station, cashier, start, List.of()));
        reject(() -> planned.openBy(shift, assignment, randomUUID(), cashier, start, List.of(manager)));
        reject(() -> planned.openBy(shift, assignment, station, cashier, start.minusNanos(1), List.of(manager)));
        reject(() -> planned.openBy(shift, assignment, station, cashier, end, List.of(manager)));
        var opened = planned.openBy(shift, assignment, station, cashier, start, List.of(manager));
        assertTrue(opened.open());
        assertEquals(new Reference(shift.id(), 2), opened.shift());
        assertEquals(assignment, opened.assignment());
        opened.requireSubmission(opened.shift(), assignment, station, courier, start);
        reject(() -> opened.openBy(opened.shift(), assignment, station, cashier, start, List.of(manager)));
    }

    @Test void reassignmentRequiresNoMoneyActivityAndANewOpening() {
        var oldManager = randomUUID();
        var manager = randomUUID();
        var replacement = randomUUID();
        var history = List.of(oldManager);
        var empty = CashierShift.Activity.VERIFIED_EMPTY;
        for (var activity : List.of(CashierShift.Activity.PRESENT, CashierShift.Activity.UNAVAILABLE))
            reject(() -> active.reassign(shift, station, manager, replacement, "CHANGE", start, activity, history, List.of()));
        reject(() -> active.reassign(shift, station, manager, replacement, "CHANGE", start, null, history, List.of()));
        reject(() -> active.reassign(shift, station, manager, replacement, " ", start, empty, history, List.of()));
        reject(() -> active.reassign(shift, station, manager, oldManager, "CHANGE", start, empty, history, List.of()));
        reject(() -> active.reassign(shift, station, manager, manager, "CHANGE", start, empty, history, List.of()));
        reject(() -> active.reassign(shift, randomUUID(), manager, replacement, "CHANGE", start, empty, history, List.of()));
        reject(() -> active.reassign(ref(), station, manager, replacement, "CHANGE", start, empty, history, List.of()));
        var pending = active.reassign(shift, station, manager, replacement, "CHANGE", start, empty, history, List.of());
        assertEquals(new Reference(assignment.id(), 2), pending.assignment());
        assertEquals(cashier, active.cashierId());
        assertEquals(replacement, pending.cashierId());
        assertFalse(pending.open());
        reject(() -> pending.requireSubmission(pending.shift(), pending.assignment(), station, courier, start));
        var managers = List.of(oldManager, manager);
        reject(() -> pending.openBy(pending.shift(), pending.assignment(), station, cashier, start, managers));
        reject(() -> pending.openBy(pending.shift(), assignment, station, replacement, start, managers));
        var reopened = pending.openBy(pending.shift(), pending.assignment(), station, replacement, start, managers);
        assertEquals(3, reopened.shift().version());
        reject(() -> reopened.requireCount(request, cashier, start));
        var scope = new Scope(ref(), reopened.shift(), reopened.assignment(), station, courier);
        reject(() -> reopened.requireCount(scope, manager, start));
        reopened.requireCount(scope, replacement, start);
    }

    @Test void missingOrInvalidSourceCannotSupplyAuthority() {
        reject(() -> new CashierShift(shift, assignment, station, cashier, end, start, true));
        reject(() -> new CashierShift(shift, assignment, station, cashier, start, start, true));
        reject(() -> new CashierShift(shift, assignment, station, null, start, end, true));
        reject(() -> active.requireCount(request, cashier, null));
        assertThrows(NullPointerException.class, () -> active.requireNoConflict(null));
        assertFalse(active.toString().contains(cashier.toString()));
    }

    private static void reject(Runnable call) { assertThrows(IllegalArgumentException.class, call::run); }
    private static Reference ref() { return new Reference(randomUUID(), 1); }
}
