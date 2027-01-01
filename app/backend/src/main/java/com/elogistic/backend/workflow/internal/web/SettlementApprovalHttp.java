package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.CodSettlementApproval;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** TEST only. Approve the frozen preparation only. Payout requires independent admission. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.settlement.approve.enabled",havingValue="true")
public final class SettlementApprovalHttp {
    /** The issuer binds this POST, key, organization and READ + APPROVE until commit. */
    public interface Admission {
        <T> T approve(StaffRequestContext.Request request, Operation operation, Function<CodSettlementAccess,T> work);
    }

    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodSettlementApproval approvals;

    public SettlementApprovalHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                     Admission admission, CodSettlementApproval approvals, Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);
        this.approvals=Objects.requireNonNull(approvals);
    }

    @PostMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/settlements/approve",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/settlements/approve"},
            consumes="application/json",produces="application/json")
    public ResponseEntity<SettlementReceiptHttp.View> approve(@PathVariable String organizationId, HttpServletRequest http) {
        var session=guard.authenticate(http);
        var original=SettlementReceiptHttp.writeCommand(organizationId,http,Action.APPROVE);
        var body=admission.approve(session,original.command(),access ->
                SettlementReceiptHttp.verified(original,approvals.approvePrepared(access,original)));
        return ReconciliationHttpGuard.response(200).body(Objects.requireNonNull(body));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception error) {
        if (error instanceof CodSettlementApproval.Conflict)
            return ReconciliationHttpGuard.response(409).body(Map.of("code","SETTLEMENT_APPROVAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(error,"SETTLEMENT_APPROVAL_UNAVAILABLE");
    }
}
