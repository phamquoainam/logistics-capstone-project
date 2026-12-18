package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationClose;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.*;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;

/** The authenticated FINANCE request and its owner-issued CLOSE proof must survive transaction completion. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.reconciliation.close.enabled", havingValue = "true")
public final class ReconciliationCloseHttp {
    public interface CloseAdmission {
        Receipt close(StaffRequestContext.Request session, UUID organization, UUID originalKey,
                      Function<CodReconciliationAccess,Receipt> work);
    }

    private final ReconciliationHttpGuard guard;
    private final CloseAdmission admission;
    private final CodReconciliationClose periods;

    public ReconciliationCloseHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            CloseAdmission admission, CodReconciliationClose periods, Environment env) {
        guard = new ReconciliationHttpGuard(requests,env);
        this.admission = Objects.requireNonNull(admission);
        this.periods = Objects.requireNonNull(periods);
    }

    @PostMapping(value = "/api/v1/finance-operations/organizations/{organizationId}/reconciliation/close",
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<ReconciliationReceiptHttp.View> close(@PathVariable String organizationId,
                                                                HttpServletRequest http) {
        var session = guard.authenticate(http);
        var command = ReconciliationReceiptHttp.parse(organizationId,http);
        var receipt = admission.close(session,command.organization(),command.key(),access -> {
            var result = periods.close(access,command);
            if (result == null || !command.day().equals(result.day())) throw new Unavailable();
            return result;
        });
        if (receipt == null || !command.day().equals(receipt.day())) throw new Unavailable();
        return response(200).body(new ReconciliationReceiptHttp.View(receipt.period(),receipt.day().toString(),
                receipt.closedAt().toString(),receipt.lines(),Long.toString(receipt.matchedVnd())));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        if (failure instanceof NetworkInput.Problem problem && problem.status == 400)
            return response(400).body(Map.of("code","VALIDATION_FAILED"));
        if (failure instanceof SecurityException)
            return response(403).body(Map.of("code","ACCESS_DENIED"));
        if (failure instanceof Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return response(503).body(Map.of("code","RECONCILIATION_CLOSE_UNAVAILABLE"));
    }
}
