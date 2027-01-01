package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;

/** No original key, no persisted period and no permission to close. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.reconciliation.preview.enabled", havingValue = "true")
public final class ReconciliationPreviewHttp {
    private final ReconciliationHttpGuard guard;
    private final ReconciliationReceiptHttp.ReadAdmission admission;
    private final CodReconciliationPreview previews;

    public ReconciliationPreviewHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            ReconciliationReceiptHttp.ReadAdmission admission, CodReconciliationPreview previews, Environment env) {
        guard = new ReconciliationHttpGuard(requests,env);
        this.admission = Objects.requireNonNull(admission);
        this.previews = Objects.requireNonNull(previews);
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record Preview(String businessDate, int lineCount, int matchedCount, String matchedVnd, String snapshotDigest,
                   String demoCutoff) {
        @Override public String toString() { return "ReconciliationPreview[redacted]"; }
    }

    @PostMapping(value = {"/api/v1/finance-operations/organizations/{organizationId}/reconciliation/preview",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/reconciliation/preview"},
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<Preview> preview(@PathVariable String organizationId, HttpServletRequest http) {
        var session = guard.authenticate(http);
        if (http.getHeader("Idempotency-Key") != null) throw NetworkInput.invalid();
        var organization = NetworkInput.id(organizationId);
        var input = NetworkInput.body(http, Set.of("businessDate"));
        var day = ReconciliationHttpGuard.date(input);
        var result = admission.read(session, organization, proof -> previews.preview(proof, organization, day));
        if (result == null || !organization.equals(result.organization()) || !day.equals(result.day()))
            throw new CodReconciliationReceipts.Unavailable();
        return response(200).body(new Preview(day.toString(), result.lineCount(), result.matchedCount(),
                Long.toString(result.matchedVnd()), result.digest(),
                result.demoCutoff() == null ? null : result.demoCutoff().toString()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        return ReconciliationHttpGuard.failure(failure, "RECONCILIATION_PREVIEW_UNAVAILABLE");
    }
}
