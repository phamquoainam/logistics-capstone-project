package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantCodStatement.Payment;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import static com.elogistic.backend.finance.internal.domain.SettlementPayout.*;
import static com.elogistic.backend.finance.internal.domain.SettlementStatement.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class SettlementStatementTests {
    private final UUID org = randomUUID(), period = randomUUID(), settlement = randomUUID();
    private final UUID shipment = randomUUID(), obligation = randomUUID(), charge = randomUUID();
    private final LocalDate date = LocalDate.of(2026, 12, 1);
    private final UUID evidence = randomUUID();
    private final Decision merchant = new Decision(randomUUID(), 1, Control.CLEAR);
    private final Decision obligationControl = new Decision(randomUUID(), 1, Control.CLEAR);
    private final String digest = finalized(3_000).allocations().sourceDigest();
    private final Approval approval = new Approval(org, settlement, 2, randomUUID(), 50_000, digest);
    private final Command command = new Command(org, settlement, 2, randomUUID(), randomUUID());
    private final Pending pending = new Pending(approval, new Attempt(randomUUID(), command, 50_000));

    private Finalized finalized(long withheld) {
        return finalized(withheld, evidence);
    }

    private Finalized finalized(long withheld, UUID proof) {
        var line = new ClosedLine(shipment, obligation, 53_000);
        var closed = new Period(org, period, date, "a".repeat(64), Set.of(line), 53_000, merchant);
        var item = new Matched(org, period, shipment, obligation, 53_000, obligationControl, Allocation.UNALLOCATED);
        var chargeLine = new Deduction(org, charge, proof, 1, withheld, 55_000, 0, 0,
                Control.CLEAR, Allocation.UNALLOCATED);
        return new Finalized(org, period, date, settlement, 2,
                calculate(closed, List.of(item), new Deductions(org, period, List.of(chargeLine))));
    }

    private Resolved result(Outcome outcome) {
        return new Resolved(pending, new Receipt(randomUUID(), pending.attempt().id(), org, settlement, 50_000, outcome));
    }

    @Test void publishesOnlyShipmentAndChargeReferencesWithMatchingVndTotals() {
        var statement = approved(finalized(3_000), pending);
        assertEquals(new MerchantCodStatement(org, settlement, date,
                List.of(new MerchantCodStatement.Shipment(shipment, 53_000)),
                List.of(new MerchantCodStatement.Deduction(charge, 3_000)),
                53_000, 3_000, 50_000, Payment.AWAITING_RESULT), statement);
        assertThrows(UnsupportedOperationException.class, statement.shipments()::clear);
        assertThrows(UnsupportedOperationException.class, statement.deductions()::clear);
        assertEquals("MerchantCodStatement[redacted]", statement.toString());
    }

    @Test void refusesAnotherDeductionProofDespiteIdenticalSettlementAndNet() {
        var original = finalized(3_000);
        var paid = result(Outcome.SUCCEEDED);
        assertEquals(Payment.PAID, approved(original, paid).payment());
        var changed = finalized(3_000, randomUUID());
        assertNotEquals(original.allocations().deductions(), changed.allocations().deductions());
        assertThrows(IllegalArgumentException.class, () -> approved(changed, paid));
    }

    @Test void requiresDefinitiveSuccessBeforeShowingPaid() {
        var snapshot = finalized(3_000);
        assertEquals(Payment.APPROVED, approved(snapshot, new Unattempted(approval)).payment());
        assertEquals(Payment.AWAITING_RESULT, approved(snapshot, pending).payment());
        assertEquals(Payment.FAILED, approved(snapshot, result(Outcome.FAILED)).payment());
        assertEquals(Payment.PAID, approved(snapshot, result(Outcome.SUCCEEDED)).payment());
        assertThrows(IllegalArgumentException.class, () -> approved(snapshot, null));
    }

    @Test void rejectsStaleOrForeignApprovalAndWrongNet() {
        var snapshot = finalized(3_000);
        for (var other : List.of(new Approval(randomUUID(), settlement, 2, randomUUID(), 50_000, digest),
                new Approval(org, randomUUID(), 2, randomUUID(), 50_000, digest),
                new Approval(org, settlement, 3, randomUUID(), 50_000, digest),
                new Approval(org, settlement, 2, randomUUID(), 49_999, digest))) {
            assertThrows(IllegalArgumentException.class, () -> approved(snapshot, new Unattempted(other)));
        }
        assertThrows(IllegalArgumentException.class, () ->
                new Finalized(org, randomUUID(), date, settlement, 2, snapshot.allocations()));
        assertThrows(IllegalArgumentException.class, () ->
                new Finalized(org, period, date.plusDays(1), settlement, 2, snapshot.allocations()));
    }

    @Test void distinguishesZeroFromNegativeAndRejectsCorruptOrRepeatedLines() {
        assertEquals(Payment.NOT_REQUIRED, zeroNet(finalized(53_000)).payment());
        assertThrows(IllegalArgumentException.class, () -> finalized(53_001));
        assertThrows(IllegalArgumentException.class, () -> zeroNet(finalized(3_000)));
        var line = new MerchantCodStatement.Shipment(shipment, 50_000);
        assertThrows(IllegalArgumentException.class, () -> new MerchantCodStatement(org, settlement, date,
                List.of(line, line), List.of(), 100_000, 0, 100_000, Payment.PAID));
        assertThrows(IllegalArgumentException.class, () -> new MerchantCodStatement(org, settlement, date,
                List.of(line), List.of(), 50_000, 1, 49_999, Payment.PAID));
    }
}
