package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodDiscrepancyResolutions;
import com.elogistic.backend.finance.api.CodDiscrepancyResolutions.*;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;

/** Separate from R24 history, controls and close. The caller cannot supply monetary values or participants. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name="finance.reconciliation.resolution.enabled", havingValue="true")
@RequestMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/reconciliation/exceptions",
        "/api/v1/finance-operations/beneficiaries/{organizationId}/reconciliation/exceptions"},
        consumes="application/json", produces="application/json")
public final class DiscrepancyResolutionHttp {
    public interface Admission {
        Receipt issue(StaffRequestContext.Request session, Binding binding, Function<CodCaseAccess,Receipt> work);
    }
    private static final Set<String> FIELDS = Set.of("caseId","caseRevision","correctingReceiptId");
    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodDiscrepancyResolutions provider;

    public DiscrepancyResolutionHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                      Admission admission, CodDiscrepancyResolutions provider, Environment env) {
        guard = new ReconciliationHttpGuard(requests,env);
        this.admission = Objects.requireNonNull(admission);
        this.provider = Objects.requireNonNull(provider);
    }

    @PostMapping("/resolve")
    public ResponseEntity<Receipt> resolve(@PathVariable String organizationId, HttpServletRequest http) {
        return execute(organizationId,http,Operation.CONFIRM);
    }

    @PostMapping("/receipt")
    public ResponseEntity<Receipt> receipt(@PathVariable String organizationId, HttpServletRequest http) {
        return execute(organizationId,http,Operation.RECEIPT);
    }

    private ResponseEntity<Receipt> execute(String org, HttpServletRequest http, Operation operation) {
        var session = guard.authenticate(http);
        var body = NetworkInput.body(http,FIELDS);
        if (!body.propertyNames().equals(FIELDS) || ReconciliationHttpGuard.positive(body.get("caseRevision"))!=1)
            throw NetworkInput.invalid();
        var b = new Binding(Action.COD_DISCREPANCY_RESOLVE,operation,NetworkInput.id(org),
                NetworkInput.id(NetworkInput.string(body,"caseId",36)),1,NetworkInput.key(http));
        var command = new Command(b,NetworkInput.id(NetworkInput.string(body,"correctingReceiptId",36)));
        var receipt = admission.issue(session,b,access -> {
            var result = operation==Operation.RECEIPT ? provider.receipt(access,command) : provider.resolve(access,command);
            if (result==null || !b.caseId().equals(result.caseId())) throw new Unavailable();
            return result;
        });
        if (receipt==null || !b.caseId().equals(receipt.caseId())) throw new Unavailable();
        return response(200).body(receipt);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        if (failure instanceof Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(failure,"RECONCILIATION_RESOLUTION_UNAVAILABLE");
    }
}
