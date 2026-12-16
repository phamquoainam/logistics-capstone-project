package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.workflow.internal.PickupAssignmentWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.closed;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.uuid;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.*;

@RestController
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-assignment-enabled", havingValue = "true")
@RequestMapping("/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/assignments")
public final class PickupAssignmentHttp {
    private static final Set<String> FIELDS = Set.of("stationVersion", "courierId");
    private static final String UNAVAILABLE = "PICKUP_ASSIGNMENT_UNAVAILABLE";
    private final PickupAssignmentWorkflow workflow;
    private final StaffRequestContext requests;

    public PickupAssignmentHttp(PickupAssignmentWorkflow workflow,
            @Qualifier("operationsRequests") StaffRequestContext requests) {
        this.workflow = workflow;
        this.requests = requests;
    }

    public record Result(UUID operationKey, UUID requestId, long requestVersion, UUID stationId,
                         long stationVersion, UUID courierId, UUID assignmentId, long assignmentVersion,
                         int parcelCount, String assignedAt) {}

    @PostMapping(consumes = "application/json")
    public ResponseEntity<Result> assign(@PathVariable String siteId, @PathVariable String requestId,
                                          HttpServletRequest http) {
        return handle(true, () -> {
            var request = new Ref(uuid(requestId), expected(http));
            var operation = key(http);
            var input = body(http, FIELDS, UNAVAILABLE);
            var version = input.get("stationVersion");
            if (!version.isIntegralNumber()) throw problem(400, "VALIDATION_FAILED");
            return new Selection(station(siteId, version.asString()), request,
                    StationDeliveryReleaseHttp.uuid(input.get("courierId")), operation);
        });
    }

    @GetMapping("/commands/{operationKey}")
    public ResponseEntity<Result> lookup(@PathVariable String siteId, @PathVariable String requestId,
                                         @PathVariable String operationKey, HttpServletRequest http) {
        return handle(false, () -> {
            closed(http, FIELDS, UNAVAILABLE);
            if (http.getHeader("Idempotency-Key") != null || !http.getParameterMap().keySet().equals(FIELDS))
                throw problem(400, "VALIDATION_FAILED");
            return new Selection(station(siteId, http.getParameter("stationVersion")),
                    new Ref(uuid(requestId), expected(http)), uuid(http.getParameter("courierId")), uuid(operationKey));
        });
    }

    static Ref station(String id, String version) {
        return new Ref(uuid(id), revision(version));
    }

    static long revision(String version) {
        if (version == null || !version.matches("[1-9][0-9]{0,15}") || Long.parseLong(version) > 9007199254740991L)
            throw problem(400, "VALIDATION_FAILED");
        return Long.parseLong(version);
    }

    ResponseEntity<Result> handle(boolean submit, Supplier<Selection> input) {
        try {
            var saved = workflow.execute(requests.current(), input, submit);
            var target = saved.selection();
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .eTag("\"" + target.request().version() + "\"")
                    .body(new Result(target.operationKey(), target.request().id(), target.request().version(),
                            target.station().id(), target.station().version(), target.courierId(), saved.assignment().id(),
                            saved.assignment().version(), saved.parcelCount(), saved.assignedAt().toString()));
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (Rejected rejected) {
            throw problem(switch (rejected.code()) {
                case RESOURCE_NOT_FOUND -> 404;
                case PRECONDITION_STALE -> 412;
                case IDEMPOTENCY_CONFLICT, STATE_CONFLICT -> 409;
            }, rejected.code().name());
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException unavailable) {
            throw problem(503, UNAVAILABLE);
        }
    }
}
