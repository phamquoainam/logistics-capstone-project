package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantCodStatement.Payment;
import com.elogistic.backend.finance.api.MerchantStatementReads.Reconciliation;
import com.elogistic.backend.finance.api.MerchantStatementReads.Totals;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class CodHistoryTests {
    private static final Instant TIME = Instant.parse("2026-12-18T01:00:00Z");

    @Test void oneDeductionForTheWholePeriodOnlyConfirmedSuccessPaysAndUnallocatedCashRemainsSeparate() {
        var first = randomUUID();
        var second = randomUUID();
        for (var payment : Payment.values()) {
            long fee = payment == Payment.NOT_REQUIRED ? 53000 : 3000;
            var statement = new MerchantCodStatement(randomUUID(), randomUUID(), LocalDate.of(2026,12,18),
                    List.of(new MerchantCodStatement.Shipment(first, 30000), new MerchantCodStatement.Shipment(second, 23000)),
                    List.of(new MerchantCodStatement.Deduction(randomUUID(), fee)), 53000, fee, 53000-fee, payment);
            var rows = List.of(new CodHistory.Collection(first, 30000, TIME, true, Reconciliation.MATCHED, statement),
                    new CodHistory.Collection(second, 23000, TIME, true, Reconciliation.MATCHED, statement),
                    new CodHistory.Collection(randomUUID(), 2000, TIME, true, Reconciliation.MATCHED, null),
                    new CodHistory.Collection(randomUUID(), 4000, TIME, false, null, null),
                    new CodHistory.Collection(randomUUID(), 5000, TIME, true, Reconciliation.HOLD, null));
            var history = CodHistory.page(null, randomUUID(), 0, rows, List.of(new CodHistory.Document(statement, TIME.plusSeconds(1))));
            assertEquals(new Totals("64000", "4000", "5000", "2000", payment == Payment.PAID ? "0" : Long.toString(53000-fee),
                    payment == Payment.PAID ? "50000" : "0", Long.toString(fee)), history.totals());
            assertEquals(6, history.total());
            assertEquals(payment, history.transactions().getFirst().payment());
            assertEquals(1, history.transactions().stream().filter(row -> row.deductionsVnd()!=null).count());
            assertThrows(IllegalStateException.class, () -> CodHistory.page(null, randomUUID(), 0, rows, List.of()));
        }
    }

    @Test void totalsSpanPagesAndDuplicatesFailClosed() {
        var rows = IntStream.range(0,21).mapToObj(n ->
                new CodHistory.Collection(randomUUID(), 10000, TIME.minusSeconds(n), false, null, null)).toList();
        var history = CodHistory.page(null, randomUUID(), 1, rows, List.of());
        assertEquals("210000", history.totals().pendingReconciliationVnd());
        assertEquals(1, history.transactions().size());
        assertEquals(rows.getLast().shipment(), history.transactions().getFirst().shipment());
        assertThrows(IllegalStateException.class, () -> CodHistory.page(null, randomUUID(), 0,
                List.of(rows.getFirst(), rows.getFirst()), List.of()));
    }
}
