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
