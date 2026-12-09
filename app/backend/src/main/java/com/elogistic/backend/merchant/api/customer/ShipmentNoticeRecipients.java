package com.elogistic.backend.merchant.api.customer;

import java.util.Optional;
import java.util.UUID;

/** Worker-only initial-Owner discovery/current-read verification. No human
 * session, role grant or recipient authority is issued by a discovered UUID. */
public interface ShipmentNoticeRecipients {
    interface Access {
        /** Genuine retained-source/exact Org binding on the owning physical transaction. */
        void requireCurrent(Object physicalTransactionResource,UUID organizationId);
        /** Genuine Identity worker admission/locks, never AccountAccess or caller metadata. */
        boolean eligibleAccount(UUID accountId);
    }
    /** Immutable initial-Owner discovery only, including inactive subjects so
     * queued notices can be blocked without fallback. Identity must subsequently
     * lock/check this exact subject; current() owns current membership/read. */
    Optional<UUID> initialOwnerReference(Access access,UUID organizationId);
    /** Reuses current membership, initial-Owner and Shipment read/facility rules. */
    boolean current(Access access,UUID organizationId,UUID recipientId,UUID facilityId);
    final class Unavailable extends RuntimeException {
        public Unavailable(){super("NOTICE_MERCHANT_RECIPIENT_UNAVAILABLE");}
    }
}
