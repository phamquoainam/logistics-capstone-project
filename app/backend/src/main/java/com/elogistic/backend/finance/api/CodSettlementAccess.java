package com.elogistic.backend.finance.api;

import java.util.UUID;

/**
 * Finance admission for one authenticated request on the issuer's original transaction, thread and connection.
 * Identity retains private session, realm, assignment, revocation and person checks through commit.
 * No DTO, command key or assignment copy confers these permissions.
 */
public interface CodSettlementAccess {
    enum Action { READ, PREPARE, APPROVE, PAYOUT }

    /** READ covers preview, history and receipt. Each write binds the original command key. */
    record Operation(UUID organization, Action action, UUID key) {
        public Operation {
            if (!valid(organization) || action == null || (action == Action.READ ? key != null : !valid(key)))
                throw new IllegalArgumentException("SETTLEMENT_OPERATION_INVALID");
        }
        @Override public String toString() { return "SettlementOperation[redacted]"; }
    }

    record Assignment(UUID actorId, UUID assignmentId, long version, Operation operation) {
        public Assignment {
            if (!valid(actorId) || !valid(assignmentId) || version < 1 || operation == null)
                throw new IllegalArgumentException("SETTLEMENT_ASSIGNMENT_INVALID");
        }
        @Override public String toString() { return "SettlementAssignment[redacted]"; }
    }

    /**
     * Require the same operation and finite assignment with COD_SETTLEMENT_READ. Writes additionally
     * require COD_SETTLEMENT_PREPARE, COD_SETTLEMENT_APPROVE or COD_PAYOUT_EXECUTE respectively.
     * Refuse expired callbacks even if the private transaction guard is still alive.
     */
    Assignment requireCurrent(Object resource, Operation operation);

    /** PAYOUT only. Resolve both accounts internally. Unknown or identical underlying persons must fail. */
    void requireDistinct(Object resource, Operation operation, UUID approvalAccountId);

    private static boolean valid(UUID id) {
        return id != null && !id.equals(new UUID(0, 0));
    }
}
