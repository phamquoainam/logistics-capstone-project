package com.elogistic.backend.pricing.internal.application.port;

import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Adapter prerequisite: the exact physical IAM transaction, never REQUIRES_NEW.
 * Canonical catalog comes through its owner's public port, not private SQL.
 * No adapter/runtime wiring exists until the genuine producer is integrated. */
public interface TariffPublicationStore {
    void requireJoinedWriteTransaction();
    Catalog catalog();
    void lockService(String serviceCode);
    Optional<Receipt> receipt(UUID actor, UUID operationKey);
    Optional<Draft> draftForUpdate(UUID id);
    boolean publicationAt(String serviceCode, Instant effectiveFrom);
    /** Mandatory protected-read audit in the same transaction; no successful projection if it fails. */
    void previewAudit(UUID actor, UUID draft, Scope route, Instant at);
    /** Persist draft CAS, optional append-only publication, immutable audit and receipt
     * atomically. Throw on a failed original-version comparison or any mandatory write. */
    void commit(Draft before, Draft after, Publication publication, Receipt receipt);
}
