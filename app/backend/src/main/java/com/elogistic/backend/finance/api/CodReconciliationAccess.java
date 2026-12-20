package com.elogistic.backend.finance.api;

import java.util.List;
import java.util.UUID;

/**
 * R24 authority issued by the authenticated workflow for one operation in TEST.
 * Identity binds the original live resource, thread, session, realm, organization,
 * current finite assignment and permissions, and retains its own checks to commit.
 * Neither an Assignment snapshot nor a successful comparison confers authority.
 */
public interface CodReconciliationAccess {
    enum Action { READ, CLOSE }

    record Assignment(UUID actorId, UUID assignmentId, long version, UUID organizationId, Action action) {
        public Assignment {
            if (invalid(actorId) || invalid(assignmentId) || invalid(organizationId) || version < 1 || action == null)
                throw new IllegalArgumentException("COD_RECONCILIATION_ASSIGNMENT_INVALID");
        }
        private static boolean invalid(UUID id) { return id == null || id.equals(new UUID(0, 0)); }
        @Override public String toString() { return "ReconciliationAssignment[redacted]"; }
    }

    /** READ requires COD_RECONCILIATION_READ. CLOSE additionally requires COD_RECONCILIATION_CLOSE. */
    Assignment requireCurrent(Object resource, UUID organizationId);

    /**
     * Only for CLOSE. Check each account against the closing actor by underlying person.
     * Participants are the full canonical set from locked receipts, never a client list.
     * Reject missing identities, aliases of the closer and changes through commit.
     */
    void requireDistinct(Object resource, UUID organizationId, List<UUID> participants);
}
