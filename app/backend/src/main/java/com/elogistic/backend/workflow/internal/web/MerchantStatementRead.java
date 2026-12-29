package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Scope;
import java.util.UUID;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import java.util.Optional;
import java.util.function.Function;

/** Invoke inside BusinessWorkspaces.inOrganization on the original authenticated transaction. */
final class MerchantStatementRead {
    private static final String PERMISSION = "cod.statement.read";

    private MerchantStatementRead() {}

    static Optional<MerchantCodStatement> lookup(Scope scope, UUID organization,
            Function<MerchantStatementReads.Access, Optional<MerchantCodStatement>> query) {
        return read(scope, organization, query, MerchantCodStatement::organization);
    }

    static Optional<MerchantStatementReads.Progress> shipment(Scope scope, UUID organization, UUID shipment,
            MerchantStatementReads finance) {
        return read(scope, organization, access -> {
            MerchantStatementReads.Access shipmentAccess = () -> {
                var org = access.requireOrganization();
                if (!scope.permits("shipment.draft.read", null) || !scope.permits("shipment.finance.read", null))
                    throw denied();
                return org;
            };
            shipmentAccess.requireOrganization();
            var found = finance.shipment(shipmentAccess, shipment);
            shipmentAccess.requireOrganization();
            return found;
        }, MerchantStatementReads.Progress::organization)
                .filter(progress -> shipment.equals(progress.shipment()));
    }

    private static <T> Optional<T> read(Scope scope, UUID organization,
            Function<MerchantStatementReads.Access, Optional<T>> query, Function<T, UUID> ownerOf) {
        if (scope == null || !valid(organization)) throw denied();
        var before = authorize(scope, organization);
        var owner = Thread.currentThread();
        class Access implements MerchantStatementReads.Access {
            private boolean active = true;
            @Override public UUID requireOrganization() {
                if (Thread.currentThread() != owner || !active || !before.equals(authorize(scope, organization)))
                    throw denied();
                return organization;
            }
        }
        var access = new Access();
        try {
            var result = query.apply(access);
            access.requireOrganization();
            if (result == null || result.isPresent() && !organization.equals(ownerOf.apply(result.get()))) throw denied();
            return result;
        } finally {
            access.active = false;
        }
    }

    private static com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Context authorize(
            Scope scope, UUID organization) {
        scope.requireCurrent();
        var context = scope.context();
        if (context == null || !organization.equals(context.organizationId()) || !valid(context.membershipId())
                || context.authorityVersion() < 1 || !context.permissions().contains(PERMISSION)
                || !scope.permits(PERMISSION, null)) throw denied();
        return context;
    }

    private static boolean valid(UUID value) {
        return value != null && !value.equals(new UUID(0, 0));
    }

    private static SecurityException denied() { return new SecurityException("RESOURCE_NOT_FOUND"); }
}
