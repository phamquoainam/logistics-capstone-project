package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Reference;
import com.elogistic.backend.workflow.internal.CourierCodOperations;
import jakarta.servlet.http.HttpServletRequest;
import com.elogistic.backend.orders.api.PendingCodBookings.Mode;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;

@RestController
@Profile("customer & identity & postgres & !prod & !production & !migration & !demo")
@ConditionalOnProperty(name = {"shipping.pilot.cod-dispatch-enabled", "shipping.pilot.cod-recovery-enabled",
        "shipping.pilot.cod-collection-enabled"}, havingValue = "true")
public final class CourierCodHttp {
    private static final String SHIPMENT =
            "/api/v1/courier/delivery-assignments/{assignmentId}/shipments/{shipmentId}";
    private static final String PATH = SHIPMENT + "/cod";
    private final CourierAdmission admission;
    private final StaffRequestContext requests;
    private final CourierCodOperations operations;
    private final String environment;

    public CourierCodHttp(CourierAdmission admission, @Qualifier("courierRequests") StaffRequestContext requests,
                          CourierCodOperations operations, Environment settings) {
        this.admission = admission;
        this.requests = requests;
        this.operations = operations;
        this.environment = settings.getRequiredProperty("shipping.pilot.environment");
    }

    record CollectionMode(UUID assignmentId, long assignmentVersion, UUID shipmentId, UUID parcelId, Mode mode) {
        CollectionMode { java.util.Objects.requireNonNull(mode); }
        @Override public String toString() { return "CollectionMode[redacted]"; }
    }

    @GetMapping(SHIPMENT + "/collection-mode")
    public ResponseEntity<CollectionMode> mode(@PathVariable String assignmentId,
            @PathVariable String shipmentId, HttpServletRequest http) {
        var request = requests.current();
        noBody(http);
        if (!http.getParameterMap().keySet().equals(Set.of("assignmentVersion", "parcelId")))
            throw CustomerProfileHttp.problem(400, "VALIDATION_FAILED");
        var assignment = new Reference(uuid(assignmentId), number(parameter(http, "assignmentVersion")));
        var anchor = new Binding(uuid(parameter(http, "parcelId")), uuid(shipmentId));
        var verified = safe(() -> admission.execute(request.encodedAccess(), request.requestId(), context ->
                operations.mode(access(admission, context, environment), assignment, anchor)));
        if (verified == null) throw CustomerProfileHttp.problem(503, "SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(new CollectionMode(assignment.assignmentId(), assignment.assignmentVersion(),
                        anchor.shipmentId(), anchor.parcelId(), verified));
    }

    @GetMapping(PATH)
    public ResponseEntity<CourierCodResponse.Amount> detail(@PathVariable String assignmentId,
            @PathVariable String shipmentId, HttpServletRequest http) {
        var request = requests.current();
        noBody(http);
        if (!http.getParameterMap().keySet().equals(Set.of("assignmentVersion")))
            throw CustomerProfileHttp.problem(400, "VALIDATION_FAILED");
        var assignment = new Reference(uuid(assignmentId), number(parameter(http, "assignmentVersion")));
        var shipment = uuid(shipmentId);
        var detail = safe(() -> admission.execute(request.encodedAccess(), request.requestId(), context ->
                operations.read(access(admission, context, environment), assignment, shipment)));
        return CourierCodResponse.detail(detail);
    }

    @PostMapping(value = PATH, consumes = "application/json")
    public ResponseEntity<CourierCodResponse.Receipt> collect(@PathVariable String assignmentId,
            @PathVariable String shipmentId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null) throw CustomerProfileHttp.problem(400, "VALIDATION_FAILED");
        var submitted = CourierCodSubmission.parse(assignmentId, shipmentId, http);
        var assignment = new Reference(uuid(assignmentId), submitted.assignmentVersion());
        var shipment = uuid(shipmentId);
        var receipt = safe(() -> admission.execute(request.encodedAccess(), request.requestId(), context -> {
            var result = operations.confirm(access(admission, context, environment), assignment, shipment, submitted);
            var verified = submitted.requireReplay(result);
            admission.meaningfulAction(context);
            return verified;
        }));
        return CourierCodResponse.receipt(submitted, receipt);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
