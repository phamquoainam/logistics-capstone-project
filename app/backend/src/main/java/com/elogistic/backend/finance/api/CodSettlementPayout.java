package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Receipt;

/** Record a single simulated intent or read its recorded status. Never dispatch a transfer. */
public interface CodSettlementPayout {
    Receipt requestApproved(CodSettlementAccess access, Original command);

    final class Conflict extends IllegalStateException {
        public Conflict(String reason) { super(reason); }
    }
}
