package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.*;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.*;
import com.elogistic.backend.finance.api.FreightDeductionApprovals.*;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.*;

/** Group D approved paths. Full binding comes only from the finite owning admission. */
@RestController @Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name="finance.freight.deduction-approval.enabled",havingValue="true")
@RequestMapping(value="/api/v1/finance-operations/freight/{obligationId}",consumes="application/json",produces="application/json")
public final class FreightDeductionHttp {
    public interface Admission {
        Receipt issue(StaffRequestContext.Request request,UUID obligation,Action action,UUID key,
            BiFunction<FreightAdjustmentAccess,Binding,Receipt> work);
    }
    private static final Set<String> FIELDS=Set.of("reviewId","reviewRevision");
    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final FreightDeductionApprovals approvals;
    public FreightDeductionHttp(@Qualifier("financeRequests") StaffRequestContext requests,Admission admission,
            FreightDeductionApprovals approvals,Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);this.approvals=Objects.requireNonNull(approvals);
    }
    @PostMapping("/approve") public ResponseEntity<Map<String,Object>> approve(@PathVariable String obligationId,HttpServletRequest http) {
        return execute(obligationId,http,Action.APPROVE);
    }
    @PostMapping("/receipt") public ResponseEntity<Map<String,Object>> receipt(@PathVariable String obligationId,HttpServletRequest http) {
        return execute(obligationId,http,Action.RECEIPT);
    }
    private ResponseEntity<Map<String,Object>> execute(String id,HttpServletRequest http,Action action) {
        var session=guard.authenticate(http);
        var body=NetworkInput.body(http,FIELDS);
        if(!body.propertyNames().equals(FIELDS))throw NetworkInput.invalid();
        var obligation=NetworkInput.id(id);var key=NetworkInput.key(http);
        var review=new Review(NetworkInput.id(NetworkInput.string(body,"reviewId",36)),positive(body.get("reviewRevision")));
        var result=admission.issue(session,obligation,action,key,(access,binding)->{
            if(binding==null || !obligation.equals(binding.obligation()) || binding.action()!=action
                    || !key.equals(binding.originalKey()))throw new SecurityException();
            return action==Action.APPROVE?approvals.approve(access,binding,review)
                :approvals.receipt(access,binding,review).orElseThrow(CodReconciliationReceipts.Unavailable::new);
        });
        if(result==null)throw new CodReconciliationReceipts.Unavailable();
        return response(200).body(Map.of("id",result.id(),"revision",result.revision(),"approvedVnd",Long.toString(result.approvedVnd())));
    }
    @ExceptionHandler(Exception.class) ResponseEntity<Map<String,String>> failure(Exception failure) {
        if(failure instanceof FreightDeductionApprovals.Conflict)
            return response(409).body(Map.of("code","FREIGHT_ORIGINAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(failure,"FREIGHT_APPROVAL_UNAVAILABLE");
    }
}
