package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.CourierFailureReporting;
import com.elogistic.backend.workflow.internal.CourierFailureReporting.Observation;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.courierAccess;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.uuid;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.body;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.expected;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.key;

/** LOCAL/TEST only. Both routes require a top-level native admission and the original observation. */
@RestController
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.courier-failure-enabled", havingValue = "true")
@RequestMapping("/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}/failures")
public final class CourierFailureHttp {
    private static final Set<String> FIELDS = Set.of("siteId", "shipmentId", "completionVersion",
            "reason", "contactOutcome", "siteVerification", "confirmed");
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final CourierFailureReporting reporting;

    public CourierFailureHttp(CourierAdmission courier, @Qualifier("courierRequests") StaffRequestContext requests,
                              CourierFailureReporting reporting) {
        this.courier = courier;
        this.requests = requests;
        this.reporting = reporting;
    }

    public record Result(UUID attemptId, String recordedAt) {
        @Override public String toString() { return "FailureResult[redacted]"; }
    }

    @PostMapping(consumes = "application/json")
    public ResponseEntity<Result> report(@PathVariable String assignmentId, @PathVariable String parcelId,
                                         HttpServletRequest request) {
        return handle(assignmentId, parcelId, request, false);
    }

    @PostMapping(value = "/receipt", consumes = "application/json")
    public ResponseEntity<Result> receipt(@PathVariable String assignmentId, @PathVariable String parcelId,
                                          HttpServletRequest request) {
        return handle(assignmentId, parcelId, request, true);
    }

    private ResponseEntity<Result> handle(String assignment, String parcel, HttpServletRequest http, boolean recovery) {
        try {
            if (TransactionSynchronizationManager.isActualTransactionActive())
                throw problem(503, "SOURCE_UNAVAILABLE");
            var request = requests.current();
            var receipt = courier.execute(request.encodedAccess(), request.requestId(), context -> {
                var actor = courierAccess(courier, context);
                var ref = new Revision(uuid(assignment), expected(http));
                var operation = key(http);
                var input = body(http, FIELDS, Set.of("note","proposedAt"), "SOURCE_UNAVAILABLE");
                var station = StationDeliveryReleaseHttp.uuid(input.get("siteId"));
                var binding = new Binding(uuid(parcel), StationDeliveryReleaseHttp.uuid(input.get("shipmentId")));
                var observed = observation(operation, binding, ref, input);
                var result = recovery ? reporting.recover(actor, station, observed)
                                      : reporting.confirm(actor, station, observed);
                if (result == null || result.attempt() == null || result.attempt().version() != 1
                        || result.recordedAt() == null) throw new IllegalStateException();
                if (!recovery) courier.meaningfulAction(context);
                return result;
            });
            // Never expose the private receipt ID, history, key, observation, or a provisional result.
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .body(new Result(receipt.attempt().id(), receipt.recordedAt().toString()));
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (DeliveryAssignments.Failure failure) {
            throw problem(switch (failure.code()) {
                case VALIDATION_FAILED -> 400;
                case AUTHORITY_REQUIRED -> 403;
                case RESOURCE_NOT_FOUND -> 404;
                case PRECONDITION_STALE -> 412;
                case STATE_CONFLICT, IDEMPOTENCY_CONFLICT -> 409;
                case ASSIGNMENT_UNAVAILABLE -> 503;
            }, failure.code().name());
        } catch (IllegalArgumentException failure) {
            if ("IDEMPOTENCY_CONFLICT".equals(failure.getMessage())) throw problem(409, "IDEMPOTENCY_CONFLICT");
            throw problem(400, "VALIDATION_FAILED");
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException unavailable) {
            throw problem(503, "SOURCE_UNAVAILABLE");
        }
    }

    private static Observation observation(UUID key, Binding binding, Revision ref, JsonNode input) {
        var version = input.get("completionVersion");
        var confirmed = input.get("confirmed");
        if (!version.isIntegralNumber() || !"1".equals(version.toString()) || !confirmed.isBoolean()
                || !confirmed.asBoolean() || !input.get("reason").isString()
                || !input.get("contactOutcome").isString() || !input.get("siteVerification").isString())
            throw problem(400, "VALIDATION_FAILED");
        if (input.has("note") && !input.get("note").isString()
                || input.has("proposedAt") && !input.get("proposedAt").isString())
            throw problem(400, "VALIDATION_FAILED");
        java.time.Instant proposed=null;
        if (input.has("proposedAt")) {
            try { proposed=java.time.Instant.parse(input.get("proposedAt").asString()); }
            catch (java.time.DateTimeException invalid) { throw problem(400, "VALIDATION_FAILED"); }
        }
        return new Observation(key, binding, ref, 1, Reason.valueOf(input.get("reason").asString()),
                ContactOutcome.valueOf(input.get("contactOutcome").asString()),
                SiteVerification.valueOf(input.get("siteVerification").asString()), true,
                input.has("note") ? input.get("note").asString() : null, proposed);
    }
}
