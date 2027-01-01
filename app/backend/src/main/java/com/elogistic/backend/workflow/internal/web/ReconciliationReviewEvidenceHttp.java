package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.*;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodReviewRecords.Receipt;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.*;

/** FIN-E-REVIEW-INGRESS-TEST-1. Metadata only, no body-supplied review result. */
@RestController @Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name="finance.reconciliation.review-evidence.enabled",havingValue="true")
@RequestMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/reconciliation/review-evidence",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/reconciliation/review-evidence"},
    consumes="application/json",produces="application/json")
public final class ReconciliationReviewEvidenceHttp {
    public interface Admission {
        Receipt issue(StaffRequestContext.Request request,Binding binding,Function<CodCaseAccess,Receipt> work);
    }
    private static final Set<String> FIELDS=Set.of("caseId","caseRevision","evidenceId","evidenceVersion");
    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodReviewRecords records;
    public ReconciliationReviewEvidenceHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            Admission admission,CodReviewRecords records,Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);this.records=Objects.requireNonNull(records);
    }
    @PostMapping("/record") public ResponseEntity<Receipt> record(@PathVariable String organizationId,HttpServletRequest http) {
        return execute(organizationId,http,Operation.CONFIRM);
    }
    @PostMapping("/receipt") public ResponseEntity<Receipt> receipt(@PathVariable String organizationId,HttpServletRequest http) {
        return execute(organizationId,http,Operation.RECEIPT);
    }
    private ResponseEntity<Receipt> execute(String org,HttpServletRequest http,Operation operation) {
        var session=guard.authenticate(http);
        var body=NetworkInput.body(http,FIELDS);
        if(!body.propertyNames().equals(FIELDS))throw NetworkInput.invalid();
        var binding=new Binding(Action.COD_CONTROL_RECORD,operation,NetworkInput.id(org),
            NetworkInput.id(NetworkInput.string(body,"caseId",36)),positive(body.get("caseRevision")),NetworkInput.key(http));
        var command=new CodControlRevisions.Command(binding,NetworkInput.id(NetworkInput.string(body,"evidenceId",36)),
            positive(body.get("evidenceVersion")));
        var result=admission.issue(session,binding,access->operation==Operation.CONFIRM
            ?records.record(access,command):records.receipt(access,command));
        if(result==null)throw new CodReconciliationReceipts.Unavailable();
        return response(200).body(result);
    }
    @ExceptionHandler(Exception.class) ResponseEntity<Map<String,String>> failure(Exception failure) {
        if(failure instanceof CodReconciliationReceipts.Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(failure,"RECONCILIATION_REVIEW_UNAVAILABLE");
    }
}
