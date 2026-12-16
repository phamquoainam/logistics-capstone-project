package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.PickupReceivingWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;

/** L011. Both an explicit configuration and the existing Operations guard are required. */
@RestController
@Profile("customer & identity")
@ConditionalOnProperty(name = "shipping.pilot.pickup-receiving-enabled", havingValue = "true")
@RequestMapping("/api/v1/ops/sites/{siteId}/pickup-receiving")
public final class PickupReceivingHttp {
    private static final String UNAVAILABLE = "PICKUP_RECEIVING_UNAVAILABLE";
    private static final Set<String> ORIGINAL = Set.of("stationVersion", "request", "assignment", "attempt");
    private static final Set<String> SCAN = Set.of("stationVersion", "request", "assignment", "attempt",
            "shipmentId", "parcelId", "barcode");
    private static final Set<String> CONFIRM = Set.of("stationVersion", "request", "assignment", "attempt", "scanIds");

    private final OperationalStaffAdmission ops;
    private final StaffRequestContext requests;
    private final PickupReceivingWorkflow workflow;

    public PickupReceivingHttp(OperationalStaffAdmission ops, @Qualifier("operationsRequests") StaffRequestContext requests,
                               PickupReceivingWorkflow workflow) {
        this.ops = ops;
        this.requests = requests;
        this.workflow = workflow;
    }

    @GetMapping
    public ResponseEntity<Page> pending(@PathVariable String siteId, HttpServletRequest http) {
        return admitted(context -> {
            closed(http, Set.of("after", "limit"), UNAVAILABLE);
            return workflow.pending(context, uuid(siteId), optional(http.getParameter("after")), limit(http.getParameter("limit")));
        });
    }

    @GetMapping("/{proofId}")
    public ResponseEntity<Detail> detail(@PathVariable String siteId, @PathVariable String proofId, HttpServletRequest http) {
        return admitted(context -> {
            closed(http, Set.of(), UNAVAILABLE);
            return workflow.detail(context, uuid(siteId), uuid(proofId));
        });
    }

    @GetMapping("/{proofId}/receipt")
    public ResponseEntity<Receipt> receipt(@PathVariable String siteId, @PathVariable String proofId, HttpServletRequest http) {
        return admitted(context -> {
            closed(http, Set.of(), UNAVAILABLE);
            return workflow.receipt(context, uuid(siteId), uuid(proofId));
        });
    }

    @PostMapping(value = "/{proofId}/scans", consumes = "application/json")
    public ResponseEntity<Scanned> scan(@PathVariable String siteId, @PathVariable String proofId, HttpServletRequest http) {
        return admitted(context -> {
            var key = StationDeliveryReleaseHttp.key(http);
            var body = StationDeliveryReleaseHttp.body(http, SCAN, UNAVAILABLE);
            var barcode = body.get("barcode");
            if (!barcode.isString() || !barcode.asString().matches("AP-P-[0-9a-f]{32}")) throw invalid();
            var parcel = new Binding(StationDeliveryReleaseHttp.uuid(body.get("parcelId")),
                    StationDeliveryReleaseHttp.uuid(body.get("shipmentId")));
            var result = workflow.scan(context, key, selection(siteId, proofId, body), parcel, barcode.asString());
            ops.meaningfulAction(context);
            return result;
        });
    }

    @PostMapping(value = "/{proofId}/confirm", consumes = "application/json")
    public ResponseEntity<Receipt> confirm(@PathVariable String siteId, @PathVariable String proofId, HttpServletRequest http) {
        return admitted(context -> {
            var key = StationDeliveryReleaseHttp.key(http);
            var body = StationDeliveryReleaseHttp.body(http, CONFIRM, UNAVAILABLE);
            var scans = body.get("scanIds");
            if (!scans.isArray() || scans.isEmpty()) throw invalid();
            var ids = new LinkedHashSet<UUID>();
            for (var id : scans) if (!ids.add(StationDeliveryReleaseHttp.uuid(id))) throw invalid();
            var result = workflow.confirm(context, key, selection(siteId, proofId, body), List.copyOf(ids));
            ops.meaningfulAction(context);
            return result;
        });
    }

    @PostMapping(value = "/{proofId}/recovery", consumes = "application/json")
    public ResponseEntity<Result> recover(@PathVariable String siteId, @PathVariable String proofId, HttpServletRequest http) {
        return admitted(context -> {
            var key = StationDeliveryReleaseHttp.key(http);
            var body = StationDeliveryReleaseHttp.body(http, ORIGINAL, UNAVAILABLE);
            return workflow.recover(context, key, selection(siteId, proofId, body));
        });
    }

    private static Selection selection(String siteId, String proofId, JsonNode body) {
        return new Selection(new Ref(uuid(siteId), version(body.get("stationVersion"))), ref(body.get("request")),
                ref(body.get("assignment")), ref(body.get("attempt")), uuid(proofId));
    }

    private static Ref ref(JsonNode node) {
        if (!node.isObject() || !node.propertyNames().equals(Set.of("id", "version"))) throw invalid();
        return new Ref(StationDeliveryReleaseHttp.uuid(node.get("id")), version(node.get("version")));
    }

    private static long version(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() < 1 || node.asLong() > 9007199254740991L)
            throw invalid();
        return node.asLong();
    }

    private <T> ResponseEntity<T> admitted(Function<Context,T> work) {
        try {
            var request = requests.current();
            var value = ops.execute(request.encodedAccess(), request.requestId(), context -> {
                var result = work.apply(context);
                if (result == null) throw problem(503, UNAVAILABLE);
                return result;
            });
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(value);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (ScopeChanged denied) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (Rejected rejected) {
            throw problem(rejected.reason() == Reason.PRECONDITION_STALE ? 412 : 409, rejected.reason().name());
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException | java.util.NoSuchElementException unavailable) {
            throw problem(503, UNAVAILABLE);
        }
    }

    private static CustomerProfileHttp.HttpProblem invalid() { return problem(400, "VALIDATION_FAILED"); }
}
