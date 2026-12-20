package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions.Amount;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = {"shipping.pilot.courier-remittance-history-enabled",
        "shipping.pilot.courier-remittance-submission-enabled"}, havingValue = "true")
public final class CourierRemittanceSubmissionHttp {
    private static final String PATH = "/api/v1/courier/sites/{stationId}/remittances";
    private static final Set<String> REVIEW = Set.of("shiftId", "shiftVersion", "shiftAssignmentId",
            "shiftAssignmentVersion", "collectionIds");

    private final StaffRequestContext requests;
    private final RemittanceWorkflow workflow;
    private final CourierRemittanceSubmissions submissions;

    public CourierRemittanceSubmissionHttp(@Qualifier("courierRequests") StaffRequestContext requests,
            RemittanceWorkflow workflow, CourierRemittanceSubmissions submissions, Environment environment) {
        CourierRemittanceReceiptHttp.requireTest(environment);
        this.requests = requests;
        this.workflow = workflow;
        this.submissions = submissions;
    }

    record Review(UUID shiftId, long shiftVersion, UUID shiftAssignmentId, long shiftAssignmentVersion,
                  boolean cashierOpened, boolean submitAuthorized, List<Amount> items) {
        @Override public String toString() { return "Review[redacted]"; }
    }

    @PostMapping(value = PATH + "/review", consumes = "application/json")
    public ResponseEntity<Review> review(@PathVariable String stationId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null || http.getHeader("Idempotency-Key") != null)
            throw problem(400, "VALIDATION_FAILED");
        var station = uuid(stationId);
        var input = body(http, REVIEW);
        var shift = new Reference(uuid(text(input.get("shiftId"))), integer(input.get("shiftVersion")));
        var desk = new Reference(uuid(text(input.get("shiftAssignmentId"))), integer(input.get("shiftAssignmentVersion")));
        var ids = input.get("collectionIds");
        if (!ids.isArray() || ids.isEmpty()) throw problem(400, "VALIDATION_FAILED");
        var selected = new LinkedHashSet<UUID>();
        for (var id : ids) if (!selected.add(uuid(text(id)))) throw problem(400, "VALIDATION_FAILED");

        var amounts = workflow.courier(request.encodedAccess(), request.requestId(), station,
                RemittanceAccess.Action.SUBMIT, (actor, access) -> List.copyOf(
                        submissions.review(access, actor, station, shift, desk, List.copyOf(selected))));
        var remaining = new HashSet<>(selected);
        for (var line : amounts) {
            if (!remaining.remove(line.collectionId()) || line.assignmentVersion() <= 0 || line.dueVnd() <= 0)
                throw problem(503, "SOURCE_UNAVAILABLE");
            CourierRemittanceReceiptHttp.mobileAmount(line.assignmentVersion());
            CourierRemittanceReceiptHttp.mobileAmount(line.dueVnd());
        }
        if (!remaining.isEmpty()) throw problem(503, "SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(new Review(
                shift.id(), shift.version(), desk.id(), desk.version(), true, true, amounts));
    }

    @PostMapping(value = PATH, consumes = "application/json")
    public ResponseEntity<Map<String, UUID>> submit(@PathVariable String stationId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null) throw problem(400, "VALIDATION_FAILED");
        var station = uuid(stationId);
        var originalKey = key(http);
        var original = CourierRemittanceReceiptHttp.parse(http);
        var id = workflow.courier(request.encodedAccess(), request.requestId(), station,
                RemittanceAccess.Action.SUBMIT, (actor, access) -> {
                    var result = submissions.submit(access, actor, station, originalKey, original);
                    if (result == null || result.equals(new UUID(0, 0))) throw problem(503, "SOURCE_UNAVAILABLE");
                    return result;
                });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("requestId", id));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
