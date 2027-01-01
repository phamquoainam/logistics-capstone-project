package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Receipt;

/** Record a single simulated intent or read its recorded status. Never dispatch a transfer. */
public interface CodSettlementPayout {
    Receipt requestApproved(CodSettlementAccess access, Original command);

    /** Explicit TEST simulation only. Post and recover each require a fresh payer admission. */
    interface Simulation {
        void post(CodSettlementAccess access,Receipt intent);
        Receipt recover(CodSettlementAccess access,Original original);
    }

    final class Conflict extends IllegalStateException {
        public Conflict(String reason) { super(reason); }
    }
}
