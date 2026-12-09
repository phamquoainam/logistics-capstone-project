package com.elogistic.backend.identity.api.pricing;

import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** Identity-issued current scoped authority. Scope values and job labels convey no authority. */
public interface PricingPublicationAdmission {
    enum Permission { TARIFF_PROPOSE, TARIFF_DRAFT, TARIFF_PUBLISH }
    enum Code { SESSION_INVALID, AUTHORITY_REQUIRED, RESOURCE_NOT_FOUND, SERVICE_UNAVAILABLE }

    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code) { super(java.util.Objects.requireNonNull(code).name()); this.code = code; }
        public Code code() { return code; }
    }

    record Scope(String serviceCode, String datasetVersion, String originCode, String destinationCode) {
        public Scope {
            if (serviceCode == null || !serviceCode.matches("[A-Z0-9_]{1,32}")
                    || datasetVersion == null || !datasetVersion.matches("[A-Z0-9_-]{1,64}")
                    || originCode == null || !originCode.matches("[A-Z0-9-]{1,32}")
                    || destinationCode == null || !destinationCode.matches("[A-Z0-9-]{1,32}")
                    || originCode.equals(destinationCode)) throw new IllegalArgumentException("PRICING_SCOPE_INVALID");
        }
    }

    record ScopedPermission(Scope scope, Permission permission, long version) {
        public ScopedPermission {
            java.util.Objects.requireNonNull(scope); java.util.Objects.requireNonNull(permission);
            if (version < 1) throw new IllegalArgumentException("PRICING_PERMISSION_VERSION_INVALID");
        }
    }

    interface Context {
        UUID accountId();
        UUID sessionId();
        String environment();
        String permissionVersion();
        Set<ScopedPermission> permissions();
        void requireCurrent();
        void require(Scope scope, Permission permission);
        void meaningfulAction();
    }

    <T> T execute(String encodedAccess, UUID requestId, Function<Context, T> work);

    /** Owner verification also rejects a caller-implemented or escaped Context. */
    default void requireCurrent(Context context) { throw new Failure(Code.SESSION_INVALID); }

    /** JDBC owner passes its bound transaction resource; equal configuration is insufficient. */
    default void requireCurrent(Context context, Object physicalTransactionResource) { throw new Failure(Code.SESSION_INVALID); }
}
