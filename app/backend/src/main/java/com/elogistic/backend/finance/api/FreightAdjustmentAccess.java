package com.elogistic.backend.finance.api;

import java.util.UUID;

/**
 * Identity-owned admission for one freight document. Never bind an HTTP body to this interface.
 * The issuer checks current session, realm, read scope and finite document assignment and
 * retains its private guard through commit. No public access may escape the issuer callback.
 */
public interface FreightAdjustmentAccess {
    enum Action { PREVIEW, APPROVE, RECEIPT }

    /** Receipt recovery uses the original approval key. A key never grants access. */
    record Binding(UUID organization, UUID shipment, UUID obligation, Action action, UUID originalKey) {
        public Binding {
            if (!valid(organization) || !valid(shipment) || !valid(obligation) || action == null
                    || (action == Action.PREVIEW ? originalKey != null : !valid(originalKey)))
                throw new IllegalArgumentException("FREIGHT_BINDING_INVALID");
        }
        @Override public String toString() { return "FreightBinding[redacted]"; }
    }

    record Assignment(UUID actorId, UUID assignmentId, long version, Binding binding) {
        public Assignment {
            if (!valid(actorId) || !valid(assignmentId) || version < 1 || binding == null)
                throw new IllegalArgumentException("FREIGHT_ASSIGNMENT_INVALID");
        }
        @Override public String toString() { return "FreightAssignment[redacted]"; }
    }

    /** Same thread, connection and resource. APPROVE also requires FREIGHT_ADJUSTMENT_APPROVE. */
    Assignment requireCurrent(Object resource, Binding binding);

    private static boolean valid(UUID id) {
        return id != null && !id.equals(new UUID(0, 0));
    }
}
