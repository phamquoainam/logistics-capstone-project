package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces.Scope;
import java.util.UUID;
import java.util.function.BiFunction;

/** Invoke inside BusinessWorkspaces.inOrganization on the original authenticated transaction. */
final class MerchantStatementRead {
    private static final String PERMISSION = "cod.statement.read";

    private MerchantStatementRead() {}

    static MerchantCodStatement detail(Scope scope, UUID organization, UUID settlement,
                                       BiFunction<UUID, UUID, MerchantCodStatement> finance) {
        if (scope == null || !valid(organization) || !valid(settlement)) throw denied();
        var before = authorize(scope, organization);
        var statement = finance.apply(organization, settlement);
        if (!before.equals(authorize(scope, organization)) || statement == null
                || !organization.equals(statement.organization()) || !settlement.equals(statement.settlement()))
            throw denied();
        return statement;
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
