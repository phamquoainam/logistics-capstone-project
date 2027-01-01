package com.elogistic.backend.finance.api;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** TEST only. Read finalized documents on the current admission transaction, using the bound organization or verified personal account.
 * Require Access before and after reading. Empty means verified absence only. Missing sources must throw.
 */
public interface MerchantStatementReads {
    interface Access {
        UUID requireOrganization();
    }

    /** Never promote a personal principal into an Organization, even if their UUIDs happen to match. */
    interface Personal extends Access {
        UUID requireAccount();
        @Override default UUID requireOrganization() { throw new SecurityException(); }
    }

    /** DEC-19 has one closed period per beneficiary and business day. */
    Optional<MerchantCodStatement> onDate(Access access, LocalDate date);
    Optional<MerchantCodStatement> detail(Access access, UUID settlement);

    enum Reconciliation { MATCHED, HOLD, CANCELLED }
    record Progress(UUID organization, UUID shipment, String amountVnd, boolean collected, boolean remitted,
                    Reconciliation reconciliation, UUID settlement, LocalDate businessDate,
                    MerchantCodStatement.Payment payment, @JsonIgnore UUID account) {
        public Progress(UUID organization, UUID shipment, String amountVnd, boolean collected, boolean remitted,
                        Reconciliation reconciliation, UUID settlement, LocalDate businessDate, MerchantCodStatement.Payment payment) {
            this(organization, shipment, amountVnd, collected, remitted, reconciliation, settlement, businessDate, payment, null);
        }
        @Override public String toString() { return "MerchantCodProgress[redacted]"; }
    }
    Optional<Progress> shipment(Access access, UUID shipment);

    record Totals(String collectedVnd, String pendingReconciliationVnd, String heldVnd,
                  String pendingSettlementVnd, String pendingPayoutVnd, String paidVnd, String deductionsVnd) {
        @Override public String toString() { return "CodTotals[redacted]"; }
    }

    /** One collection per shipment, one transaction per approved statement. Net is never prorated. */
    record Transaction(Instant recordedAt, UUID shipment, String grossVnd, Reconciliation reconciliation,
                       LocalDate businessDate, MerchantCodStatement.Payment payment, String deductionsVnd, String netVnd) {
        @Override public String toString() { return "CodTransaction[redacted]"; }
    }

    record History(UUID organization, Totals totals, int page, int total, List<Transaction> transactions,
                   @JsonIgnore UUID account) {
        public History { transactions = List.copyOf(transactions); }
        @Override public String toString() { return "CodHistory[redacted]"; }
    }
    History history(Access access, int page);
}
