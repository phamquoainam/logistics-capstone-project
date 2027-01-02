package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Selection;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.uuid;
import static com.elogistic.backend.workflow.internal.web.PickupAssignmentHttp.station;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.*;

/** Lookup uses POST so the original reason is never a URL parameter. It performs no submission. */
@RestController
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = {"shipping.pilot.pickup-assignment-enabled", "shipping.pilot.pickup-reassignment-enabled"},
        havingValue = "true")
@RequestMapping("/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments")
public final class PickupReassignmentHttp {
    private static final Set<String> FIELDS = Set.of("stationVersion", "courierId",
            "previousAssignmentId", "previousAssignmentVersion", "reason");
    private final PickupAssignmentHttp assignments;

    public PickupReassignmentHttp(PickupAssignmentHttp assignments) { this.assignments = assignments; }

    @PostMapping(value = "/reassign", consumes = "application/json")
    public ResponseEntity<PickupAssignmentHttp.Result> reassign(@PathVariable String siteId,
            @PathVariable String requestId, HttpServletRequest http) {
        return assignments.handle(true, () -> selection(siteId, requestId, http, false));
    }

    @PostMapping(value = "/reassign/lookup", consumes = "application/json")
    public ResponseEntity<PickupAssignmentHttp.Result> lookup(@PathVariable String siteId,
            @PathVariable String requestId, HttpServletRequest http) {
        return assignments.handle(false, () -> selection(siteId, requestId, http, false));
    }

    public record Revoked(java.util.UUID operationKey, java.util.UUID requestId, long requestVersion,
                          java.util.UUID stationId, long stationVersion, java.util.UUID courierId,
                          java.util.UUID assignmentId, long assignmentVersion, int parcelCount, String revokedAt) {}

    @PostMapping(value = "/revoke", consumes = "application/json")
    public ResponseEntity<Revoked> revoke(@PathVariable String siteId, @PathVariable String requestId, HttpServletRequest http) {
        return revoke(siteId, requestId, http, true);
    }

    @PostMapping(value = "/revoke/lookup", consumes = "application/json")
    public ResponseEntity<Revoked> recoverRevocation(@PathVariable String siteId, @PathVariable String requestId, HttpServletRequest http) {
        return revoke(siteId, requestId, http, false);
    }

    private ResponseEntity<Revoked> revoke(String siteId, String requestId, HttpServletRequest http, boolean submit) {
        var result = assignments.handle(submit, () -> selection(siteId, requestId, http, true));
        var saved = result.getBody();
        return ResponseEntity.ok().headers(result.getHeaders()).body(new Revoked(saved.operationKey(), saved.requestId(),
                saved.requestVersion(), saved.stationId(), saved.stationVersion(), saved.courierId(), saved.assignmentId(),
                saved.assignmentVersion(), saved.parcelCount(), saved.assignedAt()));
    }

    private static Selection selection(String siteId, String requestId, HttpServletRequest http, boolean revoke) {
        var request = new Ref(uuid(requestId), expected(http));
        var operation = key(http);
        var input = body(http, FIELDS, "PICKUP_ASSIGNMENT_UNAVAILABLE");
        var version = input.get("stationVersion");
        var previous = input.get("previousAssignmentVersion");
        var reason = input.get("reason");
        if (!version.isIntegralNumber() || !previous.isIntegralNumber() || !reason.isString())
            throw problem(400, "VALIDATION_FAILED");
        var prior = new Ref(StationDeliveryReleaseHttp.uuid(input.get("previousAssignmentId")),
                PickupAssignmentHttp.revision(previous.asString()));
        try {
            return new Selection(station(siteId, version.asString()), request,
                    StationDeliveryReleaseHttp.uuid(input.get("courierId")), operation,
                    new Replacement(prior, reason.asString(), revoke));
        } catch (IllegalArgumentException invalid) {
            throw problem(400, "VALIDATION_FAILED");
        }
    }
}
