package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Receipt;

/** Only PREPARE under the original Finance transaction. No approval or payout authority. */
public interface CodSettlementPreparation {
    Receipt prepareReviewed(CodSettlementAccess access, Original command);

    final class Conflict extends IllegalStateException {
        public Conflict(String reason) { super(reason); }
    }
}
