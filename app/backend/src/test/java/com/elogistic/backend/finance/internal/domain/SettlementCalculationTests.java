package com.elogistic.backend.finance.internal.domain;

import java.util.List;
import java.util.UUID;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import static com.elogistic.backend.finance.internal.domain.SettlementCalculation.Allocation.*;
import static com.elogistic.backend.finance.internal.domain.SettlementCalculation.Control.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class SettlementCalculationTests {
    private final UUID org = randomUUID(), period = randomUUID();
    private final Matched first = item(100_000, CLEAR), second = item(50_000, CLEAR);
    private final Set<ClosedLine> lines = Set.of(closed(first),closed(second));
    private final java.time.LocalDate date = java.time.LocalDate.of(2026, 12, 1);
    private final String snapshot = "b".repeat(64);
    private final Decision merchant = new Decision(randomUUID(), 1, CLEAR);
    private final Period source = new Period(org, period, date, snapshot, lines, 150_000, merchant);

    private ClosedLine closed(Matched item) {
        return new ClosedLine(item.shipment(),item.obligation(),item.vnd());
    }

    private Matched blocked(Matched item) {
        return new Matched(org,period,item.shipment(),item.obligation(),item.vnd(),new Decision(randomUUID(),2,BLOCKED),UNALLOCATED);
    }
    private final Deductions none = new Deductions(org,period,List.of());

    private Matched item(long amount, Control status) {
        return new Matched(org,period,randomUUID(),randomUUID(),amount,new Decision(randomUUID(),1,status),UNALLOCATED);
    }

    private Deduction charge(long amount) {
        return new Deduction(org,randomUUID(),randomUUID(),1,amount,amount,0,0,CLEAR,UNALLOCATED);
    }

    private Preview preview(Deduction... charges) {
        return calculate(source,List.of(first,second),new Deductions(org,period,List.of(charges)));
    }

    @Test void netsOnlyOutstandingApprovedAmountsAndKeepsTheInputsImmutable() {
        var charge = new Deduction(org,randomUUID(),randomUUID(),3,10_000,40_000,25_000,5_000,CLEAR,UNALLOCATED);
        var result = preview(charge,charge(15_000));
        assertEquals(150_000,result.grossVnd());
        assertEquals(25_000,result.deductionsVnd());
        assertEquals(125_000,result.netVnd());
        assertEquals(Status.READY_FOR_APPROVAL,result.status());
        assertThrows(UnsupportedOperationException.class,result.items()::clear);
        assertThrows(UnsupportedOperationException.class,result.deductions()::clear);
        assertFalse(result.toString().contains(org.toString()));
    }

    @Test void bindsClosedSnapshotEligibleSetAndDeductionRevisionRegardlessOfReadOrder() {
        var a = charge(12_000);
        var b = charge(13_000);
        var digest = preview(a, b).sourceDigest();
        assertTrue(digest.matches("[0-9a-f]{64}"));
        var reversed = calculate(source, List.of(second, first), new Deductions(org, period, List.of(b, a)));
        assertEquals(digest, reversed.sourceDigest());
        var revised = new Deduction(org, a.charge(), a.evidence(), 2, 12_000, 12_000, 0, 0, CLEAR, UNALLOCATED);
        assertNotEquals(digest, preview(revised, b).sourceDigest());
        var other = new Period(org, period, date, "c".repeat(64), lines, 150_000, merchant);
        var nextDay = new Period(org, period, date.plusDays(1), snapshot, lines, 150_000, merchant);
        for (var changed : List.of(other, nextDay))
            assertNotEquals(digest, calculate(changed, List.of(first, second),
                    new Deductions(org, period, List.of(a, b))).sourceDigest());
        assertThrows(IllegalArgumentException.class, () -> new Period(org, period, date, null, lines, 150_000, merchant));
        assertThrows(IllegalArgumentException.class, () -> new Period(org, period, date, "bad", lines, 150_000, merchant));
        var equal = item(first.vnd(), CLEAR);
        var both = new Period(org, period, date, snapshot, Set.of(closed(first), closed(equal)), 200_000, merchant);
        var left = calculate(both, List.of(first, blocked(equal)), none);
        var right = calculate(both, List.of(blocked(first), equal), none);
        assertEquals(left.netVnd(), right.netVnd());
        assertNotEquals(left.sourceDigest(), right.sourceDigest());
    }

    @Test void preventsZeroOrNegativePayoutWithoutInventingDebt() {
        assertEquals(Status.ZERO_NET,preview(charge(150_000)).status());
        var negative = preview(charge(150_001));
        assertEquals(-1,negative.netVnd());
        assertEquals(Status.REVIEW_REQUIRED,negative.status());
    }

    @Test void separatesOrganizationHoldFromIndividualHolds() {
        var result = calculate(source,List.of(first,blocked(second)),none);
        assertEquals(List.of(first),result.items());
        assertEquals(100_000,result.netVnd());
        var held = new Period(org,period,date,snapshot,lines,150_000,new Decision(randomUUID(),1,BLOCKED));
        assertThrows(IllegalArgumentException.class,()->calculate(held,List.of(first,second),none));
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(blocked(first),blocked(second)),none));
    }

    @Test void requiresExplicitEvidenceAndCompletePeriodMembership() {
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first,second),null));
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first),none));
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first,item(49_999,CLEAR)),none));
        for (var bad : List.of(
                new Matched(randomUUID(),period,second.shipment(),second.obligation(),50_000,second.current(),UNALLOCATED),
                new Matched(org,randomUUID(),second.shipment(),second.obligation(),50_000,second.current(),UNALLOCATED),
                new Matched(org,period,first.shipment(),second.obligation(),50_000,second.current(),UNALLOCATED),
                new Matched(org,period,second.shipment(),first.obligation(),50_000,second.current(),UNALLOCATED),
                new Matched(org,period,second.shipment(),second.obligation(),50_000,second.current(),ALLOCATED)))
            assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first,bad),none));
        // Neither a matching total nor a matching row count establishes exact membership.
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first,item(50_000,CLEAR)),none));
        var inconsistent = new Period(org,period,date,snapshot,lines,149_999,merchant);
        assertThrows(IllegalArgumentException.class,()->calculate(inconsistent,List.of(first,second),none));
        assertThrows(IllegalArgumentException.class,()->item(1,null));
        assertThrows(IllegalArgumentException.class,()->calculate(source,List.of(first,second),
                new Deductions(org,randomUUID(),List.of())));
    }

    @Test void rejectsPrepaidExhaustedHeldAndPreviouslyAllocatedDeductions() {
        for (long paid : List.of(91L,100L,101L))
            assertThrows(IllegalArgumentException.class,()->new Deduction(org,randomUUID(),randomUUID(),1,10,100,paid,0,CLEAR,UNALLOCATED));
        assertThrows(IllegalArgumentException.class,()->new Deduction(org,randomUUID(),randomUUID(),1,10,100,20,71,CLEAR,UNALLOCATED));
        assertThrows(IllegalArgumentException.class,()->new Deduction(org,randomUUID(),randomUUID(),1,10,100,0,0,BLOCKED,UNALLOCATED));
        assertThrows(IllegalArgumentException.class,()->new Deduction(org,randomUUID(),randomUUID(),1,10,100,0,0,CLEAR,ALLOCATED));
    }

    @Test void rejectsForeignOrDuplicateChargeAndApprovalReferences() {
        var valid = charge(5);
        for (var bad : List.of(
                new Deduction(randomUUID(),randomUUID(),randomUUID(),1,5,5,0,0,CLEAR,UNALLOCATED),
                new Deduction(org,valid.charge(),randomUUID(),1,5,5,0,0,CLEAR,UNALLOCATED),
                new Deduction(org,randomUUID(),valid.evidence(),1,5,5,0,0,CLEAR,UNALLOCATED)))
            assertThrows(IllegalArgumentException.class,()->preview(valid,bad));
    }

    @Test void refusesOverflowInsteadOfWrappingThroughZero() {
        var huge = item(Long.MAX_VALUE,CLEAR);
        var full = new Period(org,period,date,snapshot,Set.of(closed(huge),closed(second)),Long.MAX_VALUE,merchant);
        assertThrows(ArithmeticException.class,()->calculate(full,List.of(huge,second),none));
        assertThrows(ArithmeticException.class,()->preview(charge(Long.MAX_VALUE),charge(1)));
    }
}
