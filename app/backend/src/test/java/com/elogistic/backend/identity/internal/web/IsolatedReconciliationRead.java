package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer;
import com.elogistic.backend.identity.internal.web.ProductionStaffRequestAdmission.FinanceAction;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Isolated TEST callbacks bound to distinct routes on the original FINANCE request. */
public final class IsolatedReconciliationRead {
    private final ProductionFinanceChargesGuard guard;
    private final IsolatedReconciliationIssuer issuer;

    public IsolatedReconciliationRead(ProductionFinanceChargesGuard guard, IsolatedReconciliationIssuer issuer) {
        this.guard = Objects.requireNonNull(guard);
        this.issuer = Objects.requireNonNull(issuer);
    }

    public <T> T read(StaffRequestContext.Request request, UUID organization, Function<CodReconciliationAccess,T> work) {
        return guard.organizationFinance(request, organization, FinanceAction.READ, null, session ->
                issuer.issue(session, CodReconciliationAccess.Action.READ, organization, work));
    }

    public <T> T preview(StaffRequestContext.Request request, UUID organization, Function<CodReconciliationAccess,T> work) {
        return guard.organizationFinance(request, organization, FinanceAction.PREVIEW, null, session ->
                issuer.issue(session, CodReconciliationAccess.Action.READ, organization, work));
    }

    public <T> T close(StaffRequestContext.Request request, UUID organization, UUID originalKey,
                       Function<CodReconciliationAccess,T> work) {
        return guard.organizationFinance(request, organization, FinanceAction.CLOSE, originalKey, session ->
                issuer.issue(session, CodReconciliationAccess.Action.CLOSE, organization, work));
    }

    public <T> T prepare(StaffRequestContext.Request request, CodSettlementAccess.Operation operation,
                         Function<CodSettlementAccess,T> work) {
        if (operation == null || operation.action() != CodSettlementAccess.Action.PREPARE) throw new SecurityException();
        return guard.organizationFinance(request, operation.organization(), FinanceAction.SETTLEMENT_PREPARE,
                operation.key(), session -> issuer.issueSettlement(session, operation, work));
    }

    public <T> T settlement(StaffRequestContext.Request request, UUID organization, Function<CodSettlementAccess,T> work) {
        return guard.organizationFinance(request, organization, FinanceAction.SETTLEMENT, null, session ->
                issuer.issueSettlement(session, new CodSettlementAccess.Operation(
                        organization, CodSettlementAccess.Action.READ, null), work));
    }
}
