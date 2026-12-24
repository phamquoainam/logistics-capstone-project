package com.elogistic.backend.finance.api;

import java.util.UUID;

/** Reference-only confirmation of an independently reviewed Finance dossier.
 * The owning source supplies CONTROL/BALANCE contents; callers cannot submit them. */
public interface CodReviewRecords {
    record Receipt(UUID id,long revision) {
        public Receipt {
            if(id==null || id.equals(new UUID(0,0)) || revision<1)
                throw new CodReconciliationReceipts.Unavailable();
        }
    }
    Receipt record(CodCaseAccess access,CodControlRevisions.Command command);
    Receipt receipt(CodCaseAccess access,CodControlRevisions.Command command);
}
