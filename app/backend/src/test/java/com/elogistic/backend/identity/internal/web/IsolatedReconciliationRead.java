package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.infrastructure.IsolatedReconciliationIssuer;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Bind as adapter::read on ReconciliationReceiptHttp in isolated TEST. No new request or bean. */
public final class IsolatedReconciliationRead {
    private final ProductionFinanceChargesGuard guard;
    private final IsolatedReconciliationIssuer issuer;

    public IsolatedReconciliationRead(ProductionFinanceChargesGuard guard, IsolatedReconciliationIssuer issuer) {
        this.guard = Objects.requireNonNull(guard);
        this.issuer = Objects.requireNonNull(issuer);
    }

    public <T> T read(StaffRequestContext.Request request, UUID organization, Function<CodReconciliationAccess,T> work) {
        return guard.readReconciliation(request, organization, session ->
                issuer.issue(session, CodReconciliationAccess.Action.READ, organization, work));
    }
}
