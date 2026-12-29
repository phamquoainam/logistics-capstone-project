package com.elogistic.backend.pricing.internal.application.port;

import com.elogistic.backend.pricing.api.TariffPublications.*;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Adapter prerequisite: the exact physical IAM transaction, never REQUIRES_NEW.
 * Canonical catalog comes through its owner's public port, not private SQL.
 * The JDBC adapter verifies the owner's exact physical resource before and after access. */
public interface TariffPublicationStore {
    void requireJoinedWriteTransaction();
    default Catalog catalog() { return catalog(com.elogistic.backend.pricing.api.RoadService.ROAD_STANDARD); }
    Catalog catalog(com.elogistic.backend.pricing.api.RoadService service);
    void lockService(String serviceCode);
    Optional<Receipt> receipt(UUID actor, UUID operationKey);
    Optional<Draft> draftForUpdate(UUID id);
    boolean publicationAt(String serviceCode, Instant effectiveFrom);
    /** Mandatory protected-read audit in the same transaction; no successful projection if it fails. */
    void previewAudit(UUID actor, UUID draft, Scope route, Instant at);
    /** Persist draft CAS, optional append-only publication, immutable audit and receipt
     * atomically. Throw on a failed original-version comparison or any mandatory write. */
    void commit(Draft before, Draft after, Publication publication, Receipt receipt);
    default java.util.List<Draft> page(String service, String dataset, int page) { throw new IllegalStateException("PUBLICATION_READ_UNAVAILABLE"); }
    default void readAudit(UUID actor, UUID draft) { throw new IllegalStateException("PUBLICATION_READ_AUDIT_REQUIRED"); }
}
