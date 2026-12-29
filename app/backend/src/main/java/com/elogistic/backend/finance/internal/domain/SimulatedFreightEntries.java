package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments.Binding;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import java.util.List;
import java.util.UUID;

/** DEC-11 local pilot posting directions. No permission, persisted balance or payment outcome is derived here. */
public final class SimulatedFreightEntries {
    private SimulatedFreightEntries() {}

    public enum Account { STATION_CASH, FREIGHT_OFFSET }
    public enum Side { DEBIT, CREDIT }

    public record Entry(UUID station, Account account, Side side, long vnd) {
        @Override public String toString() { return "FreightEntry[redacted]"; }
    }

    /** Locked Finance obligation. A command or a Booking total alone cannot establish the amount due. */
    public record Obligation(UUID id, UUID shipment, UUID quote, long amountVnd) {
        public Obligation {
            requireIds(id, shipment, quote);
            if (amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "FreightObligation[redacted]"; }
    }

    /** From the current Finance approval, after verifying cancellation and the DEC-09 service milestone. */
    public record RefundApproval(UUID id, UUID approver, UUID obligation, UUID paymentReceipt,
                          UUID cancellation, UUID executionProof, long amountVnd) {
        public RefundApproval {
            requireIds(id, approver, obligation, paymentReceipt, cancellation, executionProof);
            if (amountVnd <= 0) throw invalid();
        }
        @Override public String toString() { return "FreightApproval[redacted]"; }
    }

    private static void requireIds(UUID... ids) {
        for (UUID id : ids) if (id == null || id.equals(new UUID(0, 0))) throw invalid();
    }

    private static void verify(Obligation due, Binding scope, Command command) {
        if (due == null || scope == null || command == null || !due.id().equals(command.obligation())
                || !due.shipment().equals(scope.shipment()) || !due.quote().equals(scope.quote())
                || due.amountVnd() != scope.amountVnd() || due.amountVnd() != command.receivedVnd()) throw invalid();
    }

    public static List<Entry> payment(Obligation due, Binding scope, Command command) {
        verify(due, scope, command);
        return pair(scope.station(), command.receivedVnd(), Account.STATION_CASH, Account.FREIGHT_OFFSET);
    }

    /** Call only after DEC-09 approval. Already returned amounts come from locked successful entries. */
    public static List<Entry> refund(Obligation due, Binding original, Command payment, CommittedCash paid,
                              RefundApproval approval, UUID executor, long alreadyReturnedVnd) {
        verify(due, original, payment);
        requireIds(executor);
        if (paid == null || approval == null || approval.approver().equals(executor)
                || !due.id().equals(approval.obligation()) || !approval.paymentReceipt().equals(paid.receiptId())
                || !payment.originalKey().equals(paid.originalKey()) || payment.receivedVnd() != paid.receivedVnd() || paid.committedAt() == null
                || !original.transaction().equals(paid.transaction()) || original.version() != paid.version()
                || !original.station().equals(paid.station()) || paid.partnerPoint() == null || paid.partnerPoint().isPresent()
                || !original.quote().equals(paid.quote()) || !original.shipment().equals(paid.shipment())
                || paid.receivedVnd() != original.amountVnd() || alreadyReturnedVnd < 0
                || alreadyReturnedVnd >= paid.receivedVnd()) throw invalid();
        long remaining = Math.subtractExact(paid.receivedVnd(), alreadyReturnedVnd);
        if (approval.amountVnd() != remaining) throw invalid();
        return pair(paid.station(), remaining, Account.FREIGHT_OFFSET, Account.STATION_CASH);
    }

    private static List<Entry> pair(UUID station, long vnd, Account debit, Account credit) {
        return List.of(new Entry(station, debit, Side.DEBIT, vnd), new Entry(station, credit, Side.CREDIT, vnd));
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("FREIGHT_EVIDENCE_MISMATCH");
    }
}
