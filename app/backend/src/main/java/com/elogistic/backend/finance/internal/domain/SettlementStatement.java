package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantCodStatement.Payment;
import java.time.LocalDate;
import java.util.UUID;

/** Project only from the owner's closed period and finalized allocations, never from a live preview. */
final class SettlementStatement {
    record Finalized(UUID organization, UUID period, LocalDate businessDate, UUID settlement, long revision,
                     SettlementCalculation.Preview allocations) {
        Finalized {
            if (allocations == null || !allocations.period().organization().equals(organization)
                    || !allocations.period().id().equals(period) || !allocations.period().businessDate().equals(businessDate)
                    || settlement == null
                    || settlement.equals(new UUID(0, 0)) || revision < 1 || allocations.netVnd() < 0)
                throw invalid();
        }
        @Override public String toString() { return "FinalizedSettlement[redacted]"; }
    }

    private SettlementStatement() {}

    static MerchantCodStatement approved(Finalized snapshot, SettlementPayout.History history) {
        if (snapshot == null || history == null) throw invalid();
        var approval = history.approval();
        if (!snapshot.organization().equals(approval.organization())
                || !snapshot.settlement().equals(approval.settlement()) || snapshot.revision() != approval.revision()
                || !snapshot.allocations().sourceDigest().equals(approval.sourceDigest())
                || snapshot.allocations().netVnd() != approval.netVnd()) throw invalid();
        return project(snapshot, switch (history) {
            case SettlementPayout.Unattempted initial -> Payment.APPROVED;
            case SettlementPayout.Pending request -> Payment.AWAITING_RESULT;
            case SettlementPayout.Resolved result -> switch (result.receipt().outcome()) {
                case SUCCEEDED -> Payment.PAID;
                case FAILED -> Payment.FAILED;
            };
        });
    }

    /** A zero balance requires completed allocation and must not synthesize a payout request or result. */
    static MerchantCodStatement zeroNet(Finalized snapshot) {
        if (snapshot == null || snapshot.allocations().netVnd() != 0) throw invalid();
        return project(snapshot, Payment.NOT_REQUIRED);
    }

    private static MerchantCodStatement project(Finalized snapshot, Payment payment) {
        var allocation = snapshot.allocations();
        return new MerchantCodStatement(snapshot.organization(), snapshot.settlement(), snapshot.businessDate(),
                allocation.items().stream().map(row ->
                        new MerchantCodStatement.Shipment(row.shipment(), row.vnd())).toList(),
                allocation.deductions().stream().map(row ->
                        new MerchantCodStatement.Deduction(row.charge(), row.approvedVnd())).toList(),
                allocation.grossVnd(), allocation.deductionsVnd(), allocation.netVnd(), payment);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("STATEMENT_UNAVAILABLE");
    }
}
