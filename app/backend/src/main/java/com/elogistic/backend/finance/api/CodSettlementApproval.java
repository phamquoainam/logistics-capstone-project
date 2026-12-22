package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Receipt;

/** Approves an existing allocation only. Its receipt never confirms a payout. */
public interface CodSettlementApproval {
    Receipt approvePrepared(CodSettlementAccess access, Original command);

    final class Conflict extends IllegalStateException {
        public Conflict(String reason) { super(reason); }
    }
}
