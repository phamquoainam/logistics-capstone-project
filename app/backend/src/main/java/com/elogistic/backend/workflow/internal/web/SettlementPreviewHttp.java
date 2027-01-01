package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementPreview;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** TEST only. A preview never reserves obligations or authorizes a payout. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.settlement.preview.enabled", havingValue = "true")
public final class SettlementPreviewHttp {
    /** Bind the CSRF-verified FINANCE request to COD_SETTLEMENT_READ until transaction completion. */
    public interface ReadAdmission {
        <T> T read(StaffRequestContext.Request session, CodSettlementAccess.Operation operation,
                   Function<CodSettlementAccess,T> work);
    }

    private final ReconciliationHttpGuard guard;
    private final ReadAdmission admission;
    private final CodSettlementPreview previews;

    public SettlementPreviewHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                 ReadAdmission admission, CodSettlementPreview previews, Environment env) {
        guard = new ReconciliationHttpGuard(requests, env);
        this.admission = Objects.requireNonNull(admission);
        this.previews = Objects.requireNonNull(previews);
    }

    record Preview(UUID periodId, String businessDate, int shipmentCount, int deductionCount,
                   String grossVnd, String deductionsVnd, String netVnd, String sourceDigest) {
        @Override public String toString() { return "SettlementPreview[redacted]"; }
    }

    @PostMapping(value = {"/api/v1/finance-operations/organizations/{organizationId}/settlements/preview",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/settlements/preview"},
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<Preview> preview(@PathVariable String organizationId, HttpServletRequest http) {
        var session = guard.authenticate(http);
        if (http.getHeader("Idempotency-Key") != null) throw NetworkInput.invalid();
        var org = NetworkInput.id(organizationId);
        var day = ReconciliationHttpGuard.date(NetworkInput.body(http, Set.of("businessDate")));
        var operation = new CodSettlementAccess.Operation(org, CodSettlementAccess.Action.READ, null);
        var result = admission.read(session, operation, access -> previews.summarize(access, org, day));
        if (result == null || !org.equals(result.organization()) || !day.equals(result.businessDate()))
            throw new IllegalStateException("INVALID_SETTLEMENT_SOURCE");
        return ReconciliationHttpGuard.response(200).body(new Preview(result.period(), day.toString(),
                result.shipmentCount(), result.deductionCount(), Long.toString(result.grossVnd()),
                Long.toString(result.deductionsVnd()), Long.toString(result.netVnd()), result.sourceDigest()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        return ReconciliationHttpGuard.failure(failure, "SETTLEMENT_PREVIEW_UNAVAILABLE");
    }
}
