package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments.Binding;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Account;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Entry;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Side;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class SimulatedFreightEntriesTests {
    private final UUID station = randomUUID();
    private final Binding scope = new Binding(randomUUID(), randomUUID(), 3, station, randomUUID(), randomUUID(), 53_000);
    private final Command cash = new Command(randomUUID(), randomUUID(), 53_000);

    private CommittedCash paid(UUID site, long revision, Optional<UUID> point) {
        return new CommittedCash(randomUUID(), cash.originalKey(), scope.transaction(), revision, site, point,
                scope.quote(), scope.shipment(), scope.amountVnd(), Instant.parse("2026-12-18T01:00:00Z"));
    }

    @Test void cashAndOutstandingRefundBalanceAtOneStation() {
        var debit = new Entry(station, Account.STATION_CASH, Side.DEBIT, 53_000);
        var credit = new Entry(station, Account.FREIGHT_OFFSET, Side.CREDIT, 53_000);
        var entries = payment(scope, cash);
        assertEquals(List.of(debit, credit), entries);
        assertThrows(UnsupportedOperationException.class, entries::clear);
        var original = paid(station, 3, Optional.empty());
        assertEquals(List.of(new Entry(station, Account.FREIGHT_OFFSET, Side.DEBIT, 53_000),
                new Entry(station, Account.STATION_CASH, Side.CREDIT, 53_000)), refund(scope,cash,original,0));
        assertEquals(List.of(new Entry(station, Account.FREIGHT_OFFSET, Side.DEBIT, 43_000),
                new Entry(station, Account.STATION_CASH, Side.CREDIT, 43_000)), refund(scope,cash,original,10_000));
    }

    @Test void rejectsMissingWrongOrExhaustedFreightEvidence() {
        for (var invalid : List.of(paid(randomUUID(), 3, Optional.empty()), paid(station, 2, Optional.empty()),
                paid(station, 3, Optional.of(randomUUID()))))
            assertThrows(IllegalArgumentException.class, () -> refund(scope, cash, invalid, 0));
        assertThrows(IllegalArgumentException.class, () -> refund(scope, cash, null, 0));
        var original = paid(station, 3, Optional.empty());
        for (long prior : List.of(-1L, 53_000L, 53_001L, Long.MAX_VALUE))
            assertThrows(IllegalArgumentException.class, () -> refund(scope, cash, original, prior));
        assertThrows(IllegalArgumentException.class, () -> refund(scope,
                new Command(cash.obligation(), randomUUID(), 53_000), original, 0));
        for (long amount : List.of(52_999L,53_001L))
            assertThrows(IllegalArgumentException.class, () -> payment(scope,
                    new Command(cash.obligation(), cash.originalKey(), amount)));
        assertThrows(IllegalArgumentException.class, () -> new Command(cash.obligation(), new UUID(0,0), 53_000));
        assertThrows(IllegalArgumentException.class, () -> new Command(cash.obligation(), randomUUID(), 0));
        assertFalse(cash.toString().contains(cash.originalKey().toString()));
    }
}
