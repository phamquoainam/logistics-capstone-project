package com.elogistic.backend.platform.api;

import java.time.Instant;

/** Exact-object private-byte cleanup, never a domain-history deletion or directory scan. */
public interface PrivateEvidenceRetention {
    enum Result { PURGED, ALREADY_ABSENT }
    /**
     * Owning server issuer only: exact persisted object/metadata and immutable server deadline.
     * Accepted POD is due at acceptedAt+7days; orphan due is the original reservation expiry.
     * A request DTO, caller time/path, copied reservation or unverified absent source cannot issue this.
     * The issuer retains current binding and rejects a changed/escaped/revoked capability.
     */
    interface DueBlob {
        PrivateEvidenceStore.Blob expected();
        Instant notBefore();
        void requireCurrent();
    }
    /** Outside DB transactions. Only an explicitly enabled dedicated filesystem namespace supports this. */
    Result purge(DueBlob due);
}
