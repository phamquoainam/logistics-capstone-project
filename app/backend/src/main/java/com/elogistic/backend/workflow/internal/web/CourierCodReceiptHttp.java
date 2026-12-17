package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CourierCodReceiptLookup;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;

@RestController
@Profile("customer & identity & postgres & !prod & !production & !migration & !demo")
@ConditionalOnProperty(name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled"},
        havingValue = "true")
public final class CourierCodReceiptHttp {
    private final CourierAdmission admission;
    private final StaffRequestContext requests;
    private final CourierCodReceiptLookup receipts;
    private final String environment;

    public CourierCodReceiptHttp(CourierAdmission admission,
            @Qualifier("courierRequests") StaffRequestContext requests,
            CourierCodReceiptLookup receipts, Environment settings) {
        this.admission = admission;
        this.requests = requests;
        this.receipts = receipts;
        this.environment = settings.getRequiredProperty("shipping.pilot.environment");
    }

    // POST carries the closed original body, not a second collection command.
    @PostMapping(value = "/api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}/cod/receipt",
            consumes = "application/json")
    public ResponseEntity<CourierCodResponse.Receipt> lookup(@PathVariable String assignmentId,
            @PathVariable String shipmentId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null) throw CustomerProfileHttp.problem(400, "VALIDATION_FAILED");
        var submitted = CourierCodSubmission.parse(assignmentId, shipmentId, http);
        var receipt = admission.execute(request.encodedAccess(), request.requestId(), context ->
                receipts.find(access(admission, context, environment), uuid(assignmentId), submitted.key()));
        // Do not return financial details before admission and all private commit checks succeed.
        return CourierCodResponse.receipt(submitted, receipt);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        if (failure instanceof CustomerProfileHttp.HttpProblem problem) return reject(problem.status, problem.code);
        if (failure instanceof IdentityCommandFailure) return reject(401, "SESSION_INVALID");
        if (failure instanceof SecurityException || failure instanceof CourierSites.ScopeChanged)
            return reject(403, "AUTHORITY_REQUIRED");
        if (failure instanceof DeliveryAssignments.Failure assignment) {
            return switch (assignment.code()) {
                case IDEMPOTENCY_CONFLICT -> reject(409, "IDEMPOTENCY_CONFLICT");
                case RESOURCE_NOT_FOUND -> reject(404, "RESOURCE_NOT_FOUND");
                case AUTHORITY_REQUIRED -> reject(403, "AUTHORITY_REQUIRED");
                case PRECONDITION_STALE -> reject(412, "PRECONDITION_STALE");
                default -> reject(503, "SOURCE_UNAVAILABLE");
            };
        }
        return reject(503, "SOURCE_UNAVAILABLE");
    }

    private static ResponseEntity<Map<String, String>> reject(int status, String code) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(Map.of("code", code));
    }
}
