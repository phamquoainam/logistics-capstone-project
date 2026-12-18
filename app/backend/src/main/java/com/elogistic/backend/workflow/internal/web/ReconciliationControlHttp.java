package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodControlRevisions;
import com.elogistic.backend.finance.api.CodControlRevisions.*;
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
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;

@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.reconciliation.controls.enabled", havingValue="true")
@RequestMapping(value="/api/v1/finance-operations/organizations/{organizationId}/reconciliation/controls",
        consumes="application/json", produces="application/json")
public final class ReconciliationControlHttp {
    public interface Admission {
        Receipt issue(StaffRequestContext.Request session, Binding binding, Function<CodCaseAccess,Receipt> work);
    }

    private static final Set<String> FIELDS = Set.of("caseId","caseRevision","evidenceId","evidenceVersion");
    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodControlRevisions controls;

    public ReconciliationControlHttp(@Qualifier("financeRequests") StaffRequestContext requests, Admission admission,
                                     CodControlRevisions controls, Environment env) {
        guard = new ReconciliationHttpGuard(requests,env);
        this.admission = Objects.requireNonNull(admission);
        this.controls = Objects.requireNonNull(controls);
    }

    @PostMapping("/record")
    public ResponseEntity<Receipt> record(@PathVariable String organizationId, HttpServletRequest http) {
        return execute(organizationId,http,Operation.CONFIRM);
    }

    @PostMapping("/receipt")
    public ResponseEntity<Receipt> receipt(@PathVariable String organizationId, HttpServletRequest http) {
        return execute(organizationId,http,Operation.RECEIPT);
    }

    private ResponseEntity<Receipt> execute(String org, HttpServletRequest http, Operation op) {
        var session = guard.authenticate(http);
        var body = NetworkInput.body(http,FIELDS);
        if (!body.propertyNames().equals(FIELDS)) throw NetworkInput.invalid();
        var binding = new Binding(Action.COD_CONTROL_RECORD,op,NetworkInput.id(org),
                NetworkInput.id(NetworkInput.string(body,"caseId",36)),positive(body.get("caseRevision")),NetworkInput.key(http));
        var command = new Command(binding,NetworkInput.id(NetworkInput.string(body,"evidenceId",36)),
                positive(body.get("evidenceVersion")));
        var result = admission.issue(session,binding,access -> {
            var receipt = op == Operation.RECEIPT ? controls.receipt(access,command) : controls.record(access,command);
            if (receipt == null) throw new Unavailable();
            return receipt;
        });
        if (result == null) throw new Unavailable();
        return response(200).body(result);
    }

    private static long positive(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) throw NetworkInput.invalid();
        return value.longValue();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        if (failure instanceof Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return ReconciliationHttpGuard.failure(failure,"RECONCILIATION_CONTROL_UNAVAILABLE");
    }
}
