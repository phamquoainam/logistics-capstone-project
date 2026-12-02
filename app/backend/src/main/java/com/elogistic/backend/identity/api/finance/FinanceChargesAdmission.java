package com.elogistic.backend.identity.api.finance;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Current Identity-owned read authority; a scope is a locator, never authority by itself. */
public interface FinanceChargesAdmission {
    enum Permission { FINANCE_CHARGES_READ }
    enum Kind { ORGANIZATION, CARRIER_SITE, PERSONAL_OBLIGATION, BUSINESS_OBLIGATION }
    enum Code { SESSION_INVALID, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, SERVICE_UNAVAILABLE }

    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(Objects.requireNonNull(code).name()); this.code = code; }
        public Code code() { return code; }
    }

    record Scope(Kind kind, UUID id) {
        public Scope {
            if (kind == null || id == null || id.equals(new UUID(0, 0)))
                throw new IllegalArgumentException("FINANCE_SCOPE_INVALID");
        }
        @Override public String toString() { return "FinanceScope[" + kind + "]"; }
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
    }

    <T> T execute(String encodedAccess, UUID requestId, Function<Context, T> work);

    /** Rejects caller implementations, escaped contexts and independent transactions. */
    default void requireCurrent(Context context) { throw new Failure(Code.SESSION_INVALID); }

    /** The owning adapter supplies its actual bound resource, not a connection configuration. */
    default void requireCurrent(Context context, Object physicalTransactionResource) {
        throw new Failure(Code.SESSION_INVALID);
    }
}
