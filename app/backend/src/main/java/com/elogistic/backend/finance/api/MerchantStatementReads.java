package com.elogistic.backend.finance.api;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** TEST only. Read finalized documents on the current admission transaction, using the bound organization.
 * Require Access before and after reading. Empty means verified absence only. Missing sources must throw.
 */
public interface MerchantStatementReads {
    interface Access {
        UUID requireOrganization();
    }

    /** DEC-19 has one closed period per organization and business day. */
    Optional<MerchantCodStatement> onDate(Access access, LocalDate date);
    Optional<MerchantCodStatement> detail(Access access, UUID settlement);

    enum Reconciliation { MATCHED, HOLD }
    record Progress(UUID organization, UUID shipment, String amountVnd, boolean collected, boolean remitted,
                    Reconciliation reconciliation, UUID settlement, LocalDate businessDate,
                    MerchantCodStatement.Payment payment) {
        @Override public String toString() { return "MerchantCodProgress[redacted]"; }
    }
    Optional<Progress> shipment(Access access, UUID shipment);
}
