package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.api.StationHandbackInbox.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.LinehaulHandoverWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** BC-077. Station queue, clerk scans and read-only recovery behind the Operations browser guard. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.station-handback-enabled", havingValue = "true")
@RequestMapping("/api/v1/ops/sites/{siteId}/handbacks")
public final class StationHandbackHttp {
    private final OperationalStaffAdmission ops;
    private final StaffRequestContext requests;
    private final StationHandbackInbox inbox;

    public StationHandbackHttp(OperationalStaffAdmission ops,
            @Qualifier("operationsRequests") StaffRequestContext requests, StationHandbackInbox inbox) {
        this.ops = ops;
        this.requests = requests;
        this.inbox = inbox;
    }

    @GetMapping
    public ResponseEntity<Page> pending(@PathVariable String siteId, HttpServletRequest request) {
        return admitted(actor -> {
            query(request, Set.of("after", "stationVersion", "limit"));
            var after = request.getParameter("after");
            var version = request.getParameter("stationVersion");
            var size = request.getParameter("limit");
            long limit = size == null ? 20 : positive(size);
            if (limit > 20 || (after == null) != (version == null)) throw problem(400, "VALIDATION_FAILED");
            var cursor = after == null ? null : new Cursor(uuid(after), positive(version));
            return inbox.pending(actor, uuid(siteId), cursor, (int) limit);
        });
    }

    @GetMapping("/{confirmationId}")
    public ResponseEntity<Detail> detail(@PathVariable String siteId, @PathVariable String confirmationId,
                                          HttpServletRequest request) {
        return admitted(actor -> {
            query(request, Set.of());
            return inbox.detail(actor, uuid(siteId), uuid(confirmationId));
        });
    }

    @PostMapping("/recovery")
    public ResponseEntity<Map<String, UUID>> recover(@PathVariable String siteId,
            HttpServletRequest request) {
        return scanRequest(siteId, request, true);
    }

    @PostMapping("/scans")
    public ResponseEntity<Map<String, UUID>> scan(@PathVariable String siteId, HttpServletRequest request) {
        return scanRequest(siteId, request, false);
    }

    private ResponseEntity<Map<String, UUID>> scanRequest(String siteId, HttpServletRequest request, boolean recovery) {
        return admitted(actor -> {
            var key = uuid(single(request, "Idempotency-Key"));
            try {
                var input = body(request, Set.of("operation", "stationVersion", "confirmation", "shipment",
                        "parcel", "label"), 1024);
                var label = text(input.get("label"));
                if (!"SCAN".equals(text(input.get("operation"))) || !label.matches("AP-P-[0-9a-f]{32}"))
                    throw problem(400, "VALIDATION_FAILED");
                var lookup = new ScanLookup(number(input.get("stationVersion")), uuid(text(input.get("confirmation"))),
                        uuid(text(input.get("shipment"))), uuid(text(input.get("parcel"))), key, label);
                var station = uuid(siteId);
                var scan = recovery ? inbox.recoverScan(actor, station, lookup) : inbox.scan(actor, station, lookup);
                return Map.of("scan", scan);
            } catch (IOException unreadable) {
                throw problem(400, "VALIDATION_FAILED");
            }
        });
    }

    private static void query(HttpServletRequest request, Set<String> fields) {
        closed(request, fields);
        try {
            if (request.getHeader("Idempotency-Key") != null || request.getInputStream().read() != -1)
                throw problem(400, "VALIDATION_FAILED");
        } catch (IOException unreadable) {
            throw unavailable();
        }
    }

    private <T> ResponseEntity<T> admitted(Function<OpsAccess, T> work) {
        try {
            var request = requests.current();
            var result = ops.execute(request.encodedAccess(), request.requestId(), context -> {
                var value = work.apply(LinehaulHandoverWorkflow.opsAccess(ops, context));
                if (value == null) throw unavailable();
                return value;
            });
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
        } catch (CustomerProfileHttp.HttpProblem rejected) {
            throw rejected;
        } catch (IdentityCommandFailure expired) {
            throw problem(401, "SESSION_INVALID");
        } catch (ScopeChanged | SecurityException denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (RuntimeException failed) {
            // This also covers deferred checks after the callback has returned.
            for (Throwable cause = failed; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql) {
                    String first = java.util.Objects.toString(sql.getMessage(), "").lines().findFirst().orElse("");
                    throw switch (first) {
                        case "ERROR: SESSION_INVALID" -> problem(401, "SESSION_INVALID");
                        case "ERROR: AUTHORITY_REQUIRED" -> problem(403, "AUTHORITY_REQUIRED");
                        case "ERROR: HANDBACK_CONFIRMATION_REQUIRED", "ERROR: HANDBACK_SCAN_MISMATCH", "ERROR: IDEMPOTENCY_CONFLICT" -> problem(404, "RESOURCE_NOT_FOUND");
                        case "ERROR: VALIDATION_FAILED" -> problem(400, "VALIDATION_FAILED");
                        default -> unavailable();
                    };
                }
            }
            throw unavailable();
        }
    }

    private static CustomerProfileHttp.HttpProblem unavailable() {
        return problem(503, "HANDBACK_QUEUE_UNAVAILABLE");
    }
}
