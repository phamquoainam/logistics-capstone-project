package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments.Binding;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import java.util.List;
import java.util.UUID;

/** DEC-11 local pilot posting directions. No permission, persisted balance or payment outcome is derived here. */
final class SimulatedFreightEntries {
    private SimulatedFreightEntries() {}

    enum Account { STATION_CASH, FREIGHT_OFFSET }
    enum Side { DEBIT, CREDIT }

    record Entry(UUID station, Account account, Side side, long vnd) {
        @Override public String toString() { return "FreightEntry[redacted]"; }
    }

    static List<Entry> payment(Binding scope, Command command) {
        if (scope.amountVnd() != command.receivedVnd()) throw invalid();
        return pair(scope.station(), command.receivedVnd(), Account.STATION_CASH, Account.FREIGHT_OFFSET);
    }

    /** Call only after DEC-09 approval. Already returned amounts come from locked successful entries. */
    static List<Entry> refund(Binding original, Command payment, CommittedCash paid, long alreadyReturnedVnd) {
        if (paid == null || paid.receiptId() == null || paid.receiptId().equals(new UUID(0, 0))
                || !payment.originalKey().equals(paid.originalKey()) || payment.receivedVnd() != paid.receivedVnd() || paid.committedAt() == null
                || !original.transaction().equals(paid.transaction()) || original.version() != paid.version()
                || !original.station().equals(paid.station()) || paid.partnerPoint() == null || paid.partnerPoint().isPresent()
                || !original.quote().equals(paid.quote()) || !original.shipment().equals(paid.shipment())
                || paid.receivedVnd() != original.amountVnd() || alreadyReturnedVnd < 0
                || alreadyReturnedVnd >= paid.receivedVnd()) throw invalid();
        return pair(paid.station(), Math.subtractExact(paid.receivedVnd(), alreadyReturnedVnd),
                Account.FREIGHT_OFFSET, Account.STATION_CASH);
    }

    private static List<Entry> pair(UUID station, long vnd, Account debit, Account credit) {
        return List.of(new Entry(station, debit, Side.DEBIT, vnd), new Entry(station, credit, Side.CREDIT, vnd));
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("FREIGHT_EVIDENCE_MISMATCH");
    }
}
