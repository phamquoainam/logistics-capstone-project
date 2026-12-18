package com.elogistic.backend.finance.api;

import java.util.List;
import java.util.UUID;

/** Issued by Identity in TEST for one case in one live transaction. Not a bearer credential. */
public interface CodCaseAccess {
    enum Action {
        COD_CONTROL_RECORD, COD_DISCREPANCY_RESOLVE,
        COD_CORRECTION_COURIER, COD_CORRECTION_CASHIER
    }
    enum Operation { PREVIEW, CONFIRM, RECEIPT }

    /** scopeId is the Station for corrections, Organization otherwise.
     * revision is the assigned case revision, not the expected control sequence.
     * RECEIPT uses the original CONFIRM key and never authorizes mutation. */
    record Binding(Action action, Operation operation, UUID scopeId, UUID caseId, long revision, UUID originalKey) {
        public Binding {
            if (action == null || operation == null || invalid(scopeId) || invalid(caseId) || revision < 1
                    || (operation == Operation.PREVIEW
                        ? originalKey != null || action == Action.COD_CONTROL_RECORD || action == Action.COD_DISCREPANCY_RESOLVE
                        : invalid(originalKey))) throw new SecurityException();
        }
        @Override public String toString() { return "CodCaseBinding[redacted]"; }
    }

    record Assignment(UUID actorId, UUID assignmentId, long version, Binding binding) {
        public Assignment {
            if (invalid(actorId) || invalid(assignmentId) || version < 1 || binding == null) throw new SecurityException();
        }
        @Override public String toString() { return "CodCaseAssignment[redacted]"; }
    }

    private static boolean invalid(UUID value) { return value == null || value.equals(new UUID(0,0)); }

    /**
     * Check the original thread, resource, connection, current session, READ and action-specific
     * permission plus finite assignment. Retain checks through commit, including on recovery.
     * Finance independently verifies the locked case, original content and monetary evidence.
     */
    Assignment requireCurrent(Object resource, Binding binding);

    /**
     * Verify underlying people against the actor. Finance supplies canonical counterparties,
     * never client input. Courier vs Cashier, resolver vs all original and correcting parties,
     * control recorder vs all affected cash participants and closing/approving/paying parties.
     * Reject incomplete evidence, unmapped identities, aliases and revocation through commit.
     */
    void requireDistinct(Object resource, Binding binding, List<UUID> participants);
}
