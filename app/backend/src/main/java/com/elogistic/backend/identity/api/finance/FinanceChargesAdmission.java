package com.elogistic.backend.identity.api.finance;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Current Identity-owned read authority; a scope is a locator, never authority by itself. */
public interface FinanceChargesAdmission {
    enum Permission { FINANCE_CHARGES_READ }
    enum Kind { ORGANIZATION, FACILITY, PERSONAL_OBLIGATION, BUSINESS_OBLIGATION }
    enum OwnerType { PERSONAL, BUSINESS }
    enum Code { SESSION_INVALID, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, SERVICE_UNAVAILABLE }

    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(Objects.requireNonNull(code).name()); this.code = code; }
        public Code code() { return code; }
    }

    record Scope(Kind kind, UUID id, UUID organizationId) {
        public Scope(Kind kind, UUID id) { this(kind, id, null); }
        public Scope {
            if (kind == null || !identifier(id)
                    || (kind == Kind.FACILITY ? !identifier(organizationId) : organizationId != null))
                throw new IllegalArgumentException("FINANCE_SCOPE_INVALID");
        }
        public static Scope organization(UUID id) { return new Scope(Kind.ORGANIZATION, id); }
        public static Scope facility(UUID organizationId, UUID id) { return new Scope(Kind.FACILITY, id, organizationId); }
        public static Scope personalObligation(UUID id) { return new Scope(Kind.PERSONAL_OBLIGATION, id); }
        public static Scope businessObligation(UUID id) { return new Scope(Kind.BUSINESS_OBLIGATION, id); }
        @Override public String toString() { return "FinanceScope[" + kind + "]"; }
    }

    /** Actual immutable Finance-row references supplied by its owning adapter, never client authority. */
    record Resource(OwnerType ownerType, UUID obligationId, UUID shipmentId, UUID organizationId, UUID facilityId) {
        public Resource {
            if (ownerType == null || !identifier(obligationId) || !identifier(shipmentId)
                    || ownerType == OwnerType.PERSONAL && (organizationId != null || facilityId != null)
                    || ownerType == OwnerType.BUSINESS && (!identifier(organizationId) || facilityId != null && !identifier(facilityId)))
                throw new IllegalArgumentException("FINANCE_RESOURCE_INVALID");
        }
        @Override public String toString() { return "FinanceResource[" + ownerType + "]"; }
    }

    record ScopedPermission(Scope scope, Permission permission, long version) {
        public ScopedPermission {
            Objects.requireNonNull(scope); Objects.requireNonNull(permission);
            if (version < 1) throw new IllegalArgumentException("FINANCE_PERMISSION_VERSION_INVALID");
        }
    }

    interface Context {
        UUID accountId();
        UUID sessionId();
        UUID realmId();
        String environment();
        String permissionVersion();
        Set<ScopedPermission> permissions();
        void requireCurrent();
        void require(Scope scope, Permission permission);
        default void require(Resource resource, Permission permission) { throw new Failure(Code.RESOURCE_NOT_FOUND); }
    }

    <T> T execute(String encodedAccess, UUID requestId, Function<Context, T> work);

    /** Rejects caller implementations, escaped contexts and independent transactions. */
    default void requireCurrent(Context context) { throw new Failure(Code.SESSION_INVALID); }

    /** The owning adapter supplies its actual bound resource, not a connection configuration. */
    default void requireCurrent(Context context, Object physicalTransactionResource) {
        throw new Failure(Code.SESSION_INVALID);
    }

    private static boolean identifier(UUID value) { return value != null && !value.equals(new UUID(0, 0)); }
}
