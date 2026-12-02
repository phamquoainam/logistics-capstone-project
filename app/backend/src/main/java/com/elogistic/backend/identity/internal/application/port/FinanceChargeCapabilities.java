package com.elogistic.backend.identity.internal.application.port;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission.Kind;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission.Permission;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Transport-independent management inside the existing owner-issued SYSTEM callback. */
public interface FinanceChargeCapabilities {
    enum Operation { GRANT, REVOKE }
    record Grant(UUID accountId, long expectedTargetVersion, Kind scopeKind, UUID scopeId,
            UUID organizationId, Permission permission, Instant effectiveFrom, Instant effectiveTo, String reason) {
        @Override public String toString() { return "FinanceCapabilityGrant[redacted]"; }
    }
    record Revoke(UUID accountId, long expectedTargetVersion, UUID capabilityId, long expectedVersion, String reason) {
        @Override public String toString() { return "FinanceCapabilityRevoke[redacted]"; }
    }
    record Capability(UUID id, Kind scopeKind, UUID scopeId, UUID organizationId, Permission permission,
            long version, Instant effectiveFrom, Instant effectiveTo) {}
    record Page(UUID accountId, long targetVersion, List<Capability> items) {
        public Page { items = List.copyOf(items); }
    }
    record Receipt(UUID operationId, UUID targetId, UUID capabilityId, Operation operation,
            long committedVersion, long capabilityVersion, String outcome, boolean replayed) {}

    Receipt grant(StaffAdministration.Context context, UUID operationId, Grant command);
    Receipt revoke(StaffAdministration.Context context, UUID operationId, Revoke command);
    Page list(StaffAdministration.Context context, UUID target);
    Receipt receipt(StaffAdministration.Context context, UUID target, UUID operationId);
}
