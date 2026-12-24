package com.elogistic.backend.finance.api;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import java.util.List;
import java.util.UUID;

/** Both operations run under current SUBMIT admission, in separate issuer-owned transactions. */
public interface CourierRemittanceSubmissions {
    record Amount(UUID collectionId, long assignmentVersion, long dueVnd) {
        @Override public String toString() { return "Amount[redacted]"; }
    }

    /** Positive result only. No reusable permission or proof crosses the transaction boundary. */
    List<Amount> review(RemittanceAccess access, UUID courier, UUID station, Reference shift,
                        Reference assignment, List<UUID> collections);

    UUID submit(RemittanceAccess access, UUID courier, UUID station, UUID key, Original original);
}
