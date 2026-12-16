package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierPickupCommands;
import com.elogistic.backend.dispatch.api.CourierPickupCommands.*;
import com.elogistic.backend.dispatch.api.CourierPickupReads;
import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.DeliveryAssignmentReadsHttp.*;
import static com.elogistic.backend.workflow.internal.web.StationDeliveryReleaseHttp.*;

/** No default activation. Both lookup and submission require live PICKUP_CONFIRM. */
@RestController
@Profile("customer & identity")
@ConditionalOnProperty(name = "shipping.pilot.courier-pickup-command-enabled", havingValue = "true")
@RequestMapping("/api/v1/courier/pickup-assignments/{assignmentId}")
public final class CourierPickupCommandsHttp {
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final CourierPickupCommands commands;

    public CourierPickupCommandsHttp(CourierAdmission courier,
            @Qualifier("courierRequests") StaffRequestContext requests, CourierPickupCommands commands) {
        this.courier = courier;
        this.requests = requests;
        this.commands = commands;
    }

    @PostMapping(value = "/scans", consumes = "application/json")
    public ResponseEntity<Map<String,Object>> scan(@PathVariable String assignmentId, HttpServletRequest http) {
        return handle(assignmentId, http, Kind.SCAN, null);
    }

    @PostMapping(value = "/confirm", consumes = "application/json")
    public ResponseEntity<Map<String,Object>> collect(@PathVariable String assignmentId, HttpServletRequest http) {
        return handle(assignmentId, http, Kind.COLLECT, null);
    }

    @PostMapping(value = "/failures", consumes = "application/json")
    public ResponseEntity<Map<String,Object>> failure(@PathVariable String assignmentId, HttpServletRequest http) {
        return handle(assignmentId, http, Kind.FAIL, null);
    }

    @GetMapping("/commands/{operationKey}")
    public ResponseEntity<Map<String,Object>> recover(@PathVariable String assignmentId,
            @PathVariable String operationKey, HttpServletRequest http) {
        return handle(assignmentId, http, null, operationKey);
    }

    private ResponseEntity<Map<String,Object>> handle(String assignment, HttpServletRequest http,
                                                       Kind kind, String recoveryKey) {
        try {
            var request = requests.current();
            var receipt = courier.execute(request.encodedAccess(), request.requestId(), context -> {
                var access = courierAccess(courier, context);
                var id = uuid(assignment);
                UUID operation;
                CommandReceipt result;
                if (kind == null) {
                    closed(http, Set.of(), "PICKUP_UNAVAILABLE");
                    if (http.getHeader("Idempotency-Key") != null || http.getHeader("If-Match") != null)
                        throw problem(400, "VALIDATION_FAILED");
                    operation = uuid(recoveryKey);
                    result = commands.lookup(access, id, operation);
                } else {
                    operation = key(http);
                    var ref = new Ref(id, expected(http));
                    var input = command(kind, http);
                    result = commands.execute(access, ref, operation, input);
                    if (result == null || result.assignmentVersion() != ref.version() || !result.matches(input))
                        throw problem(503, "PICKUP_UNAVAILABLE");
                }
                courier.requireCurrent(context);
                if (result == null || !id.equals(result.assignmentId()) || !operation.equals(result.operationKey()))
                    throw problem(503, "PICKUP_UNAVAILABLE");
                if (kind != null) courier.meaningfulAction(context);
                return result;
            });
            var fields = new LinkedHashMap<String,Object>();
            fields.put("operationKey", receipt.operationKey());
            fields.put("assignmentId", receipt.assignmentId());
            fields.put("assignmentVersion", receipt.assignmentVersion());
            fields.put("kind", receipt.kind().name());
            fields.put("recordedAt", receipt.recordedAt().toString());
            if (receipt.kind() == Kind.SCAN) {
                fields.put("scanId", receipt.scanId());
                fields.put("parcelId", receipt.parcelId());
            }
            if (receipt.kind() == Kind.FAIL) fields.put("reason", receipt.reason().name());
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .eTag("\"" + receipt.assignmentVersion() + "\"").body(fields);
        } catch (IdentityCommandFailure denied) {
            throw problem(401, "SESSION_INVALID");
        } catch (CourierPickupReads.NotFound missing) {
            throw problem(404, "RESOURCE_NOT_FOUND");
        } catch (CourierSites.ScopeChanged changed) {
            throw problem(403, "AUTHORITY_REQUIRED");
        } catch (Rejected conflict) {
            throw problem(conflict.code() == Code.PRECONDITION_STALE ? 412 : 409, conflict.code().name());
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException
                 | IllegalStateException unavailable) {
            throw problem(503, "PICKUP_UNAVAILABLE");
        }
    }

    private static Command command(Kind kind, HttpServletRequest http) {
        return switch (kind) {
            case SCAN -> {
                var input = body(http, Set.of("parcelId", "shipmentId", "barcode"), "PICKUP_UNAVAILABLE");
                var label = input.get("barcode");
                if (!label.isString() || !label.asString().matches("AP-P-[0-9a-f]{32}"))
                    throw problem(400, "VALIDATION_FAILED");
                yield new Scan(new Binding(uuid(input.get("parcelId")), uuid(input.get("shipmentId"))), label.asString());
            }
            case COLLECT -> {
                var input = body(http, Set.of("received", "scanIds"), "PICKUP_UNAVAILABLE");
                var received = input.get("received");
                var scans = input.get("scanIds");
                if (!received.isBoolean() || !received.asBoolean() || !scans.isArray() || scans.isEmpty())
                    throw problem(400, "VALIDATION_FAILED");
                var ids = new LinkedHashSet<UUID>();
                for (var item : scans) if (!ids.add(uuid(item))) throw problem(400, "VALIDATION_FAILED");
                yield new Confirm(true, List.copyOf(ids));
            }
            case FAIL -> {
                var reason = body(http, Set.of("reason"), "PICKUP_UNAVAILABLE").get("reason");
                if (!reason.isString()) throw problem(400, "VALIDATION_FAILED");
                try { yield new Fail(Reason.valueOf(reason.asString())); }
                catch (IllegalArgumentException invalid) { throw problem(400, "VALIDATION_FAILED"); }
            }
        };
    }
}
