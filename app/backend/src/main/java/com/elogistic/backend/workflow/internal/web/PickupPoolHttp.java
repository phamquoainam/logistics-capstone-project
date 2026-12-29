package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands;
import com.elogistic.backend.dispatch.api.PickupPoolReads.Candidates;
import com.elogistic.backend.dispatch.api.PickupPoolReads.Courier;
import com.elogistic.backend.dispatch.api.PickupPoolReads.Query;
import com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.orders.api.PickupRequestReads.PoolCursor;
import com.elogistic.backend.workflow.internal.PickupPoolWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;

@RestController
@Profile("customer & identity & postgres")
@ConditionalOnProperty(name = "shipping.pilot.pickup-assignment-enabled", havingValue = "true")
public final class PickupPoolHttp {
    private static final String UNAVAILABLE = "PICKUP_POOL_UNAVAILABLE";
    private static final Set<String> KEYS = Set.of("stationVersion", "date", "limit", "afterRecordedAt", "afterRequestId", "requestId");
    private final PickupPoolWorkflow workflow;
    private final StaffRequestContext requests;

    public PickupPoolHttp(PickupPoolWorkflow workflow, @Qualifier("operationsRequests") StaffRequestContext requests) {
        this.workflow = workflow;
        this.requests = requests;
    }

    public record Item(UUID requestId, long requestVersion, String start, String end, String zone, int parcelCount,
                       String locality, String administrativeArea) {
        @Override public String toString() { return "PickupPoolItem[redacted]"; }
    }
    public record Next(String recordedAt, UUID requestId) {}
    public record Result(UUID stationId, long stationVersion, List<Item> items, Next next) {}

    public record Directory(UUID stationId, long stationVersion, UUID requestId, long requestVersion,
                            List<Courier> items, UUID nextAfter,
                            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                            UUID recommendedCourierId) {
        @Override public String toString() { return "PickupDirectory[redacted]"; }
    }

    @GetMapping("/api/v1/ops/sites/{siteId}/pickup-recoveries")
    public ResponseEntity<List<Recovery>> recoveries(@PathVariable String siteId, HttpServletRequest http) {
        closed(http, Set.of("stationVersion"), UNAVAILABLE);
        var station = PickupAssignmentHttp.station(siteId,http.getParameter("stationVersion"));
        return handle(() -> workflow.recoveries(requests.current(),station));
    }

    @PostMapping(value="/api/v1/ops/sites/{siteId}/pickup-recoveries/{consentId}",consumes="application/json")
    public ResponseEntity<Recovery> confirm(@PathVariable String siteId, @PathVariable String consentId, HttpServletRequest http) {
        var key = StationDeliveryReleaseHttp.key(http);
        var version = StationDeliveryReleaseHttp.body(http,Set.of("stationVersion"),UNAVAILABLE).get("stationVersion");
        if (!version.isIntegralNumber()) throw problem(400,"VALIDATION_FAILED");
        var station = PickupAssignmentHttp.station(siteId,version.asString());
        return handle(() -> workflow.confirm(requests.current(),station,uuid(consentId),key));
    }

    @GetMapping("/api/v1/ops/sites/{siteId}/pickup-requests/{requestId}/couriers")
    public ResponseEntity<Directory> candidates(@PathVariable String siteId, @PathVariable String requestId,
                                                 HttpServletRequest http) {
        return handle(() -> {
            var page = workflow.candidates(requests.current(), () -> {
                closed(http, Set.of("stationVersion", "requestVersion", "after", "limit",
                        "previousAssignmentId", "previousAssignmentVersion"), UNAVAILABLE);
                if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null)
                    throw problem(400, "VALIDATION_FAILED");
                int size = limit(http.getParameter("limit"));
                if (size > 25) throw problem(400, "VALIDATION_FAILED");
                var prior = http.getParameter("previousAssignmentId");
                var version = http.getParameter("previousAssignmentVersion");
                if ((prior == null) != (version == null)) throw problem(400, "VALIDATION_FAILED");
                return new Candidates(PickupAssignmentHttp.station(siteId, http.getParameter("stationVersion")),
                        PickupAssignmentHttp.station(requestId, http.getParameter("requestVersion")),
                        optional(http.getParameter("after")), size,
                        prior == null ? null : PickupAssignmentHttp.station(prior, version));
            });
            return new Directory(page.station().id(), page.station().version(), page.request().id(),
                    page.request().version(), page.items(), page.nextAfter(),
                    "pickup-recommendation".equals(http.getHeader("Prefer")) ? page.recommendedCourierId() : null);
        });
    }

    @GetMapping("/api/v1/ops/sites/{siteId}/pickup-requests")
    public ResponseEntity<Result> list(@PathVariable String siteId, HttpServletRequest http) {
        return handle(() -> {
            var page = workflow.list(requests.current(), () -> query(siteId, http));
            var rows = page.items().stream().map(row -> new Item(row.request().id(), row.request().version(),
                    row.slot().start().toString(), row.slot().end().toString(), row.slot().zone().getId(),
                    row.parcelCount(), row.area().locality(), row.area().administrativeArea())).toList();
            var next = page.next();
            return new Result(page.station().id(), page.station().version(), rows,
                    next == null ? null : new Next(next.recordedAt().toString(), next.requestId()));
        });
    }

    private static <T> ResponseEntity<T> handle(java.util.function.Supplier<T> read) {
        try {
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(read.get());
        } catch (PickupAssignmentCommands.Rejected rejected) {
            if (rejected.code() == PickupAssignmentCommands.Code.IDEMPOTENCY_CONFLICT)
                throw problem(409, "IDEMPOTENCY_CONFLICT");
            if (rejected.code() == PickupAssignmentCommands.Code.PRECONDITION_STALE)
                throw problem(412, "PRECONDITION_STALE");
            throw problem(503, UNAVAILABLE);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierSites.ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | CoverageAdministration.Failure | IllegalStateException unavailable) {
            throw problem(503, UNAVAILABLE);
        }
    }

    private static Query query(String siteId, HttpServletRequest http) {
        closed(http, KEYS, UNAVAILABLE);
        var time = http.getParameter("afterRecordedAt");
        var id = http.getParameter("afterRequestId");
        var date = http.getParameter("date");
        if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null
                || (time == null) != (id == null) || time != null && time.length() > 27
                || date != null && !date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw problem(400, "VALIDATION_FAILED");
        try {
            var after = time == null ? null : new PoolCursor(Instant.parse(time), uuid(id));
            if (after != null && !time.equals(after.recordedAt().toString())) throw problem(400, "VALIDATION_FAILED");
            return new Query(PickupAssignmentHttp.station(siteId, http.getParameter("stationVersion")),
                    date == null ? null : LocalDate.parse(date), after, limit(http.getParameter("limit")),
                    optional(http.getParameter("requestId")));
        } catch (IllegalArgumentException | DateTimeException invalid) {
            throw problem(400, "VALIDATION_FAILED");
        }
    }
}
