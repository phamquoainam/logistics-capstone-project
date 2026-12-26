package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.workflow.internal.CustomerReturnWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Approved group E request, receipt and own history. These never approve a Return or move custody. */
@RestController
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.customer-return-enabled",havingValue="true")
@RequestMapping("/api/v1/customer/shipments/{shipmentId}/actions")
public final class CustomerReturnHttp {
    private final CustomerReturnWorkflow workflow;
    private final CustomerRequestContext sessions;
    private final Environment environment;
    private final String origin;

    public CustomerReturnHttp(CustomerReturnWorkflow workflow, CustomerRequestContext sessions, Environment env) {
        this.workflow=workflow;this.sessions=sessions;this.environment=env;
        origin=env.getRequiredProperty("identity.security.origin");requireEnabled();
    }

    private void requireEnabled() {
        if(!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                ||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
                ||!environment.getProperty("shipping.pilot.customer-return-enabled",Boolean.class,false))
            throw problem(503,"RETURN_SOURCE_UNAVAILABLE");
    }

    @PostMapping("/request")
    public ResponseEntity<?> request(@PathVariable String shipmentId, HttpServletRequest http)throws IOException {
        return execute(shipmentId,http,true);
    }

    @PostMapping("/receipt")
    public ResponseEntity<?> receipt(@PathVariable String shipmentId, HttpServletRequest http)throws IOException {
        return execute(shipmentId,http,false);
    }

    @PostMapping("/history")
    public ResponseEntity<?> history(@PathVariable String shipmentId, HttpServletRequest http)throws IOException {
        var input=input(http,false);var shipment=uuid(shipmentId);
        var saved=workflow.history(sessions.current(),input.organization(),input.facility(),shipment);
        if(saved.isEmpty())return ResponseEntity.noContent().headers(PublicShipmentTrackingHttp.headers()).build();
        var original=saved.orElseThrow();
        return response(shipment,original.parcels(),original.receipt());
    }

    @PostMapping("/preview")
    public ResponseEntity<?> preview(@PathVariable String shipmentId,HttpServletRequest http)throws IOException {
        var input=input(http,true);
        var selection=new CustomerReturnRequests.Selection(uuid(shipmentId),input.parcels());
        var verified=workflow.preview(sessions.current(),input.organization(),input.facility(),selection);
        if(!selection.equals(verified))throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(Map.of(
                "shipmentId",verified.shipment(),"parcelIds",verified.parcels(),"state","CAN_REQUEST"));
    }

    private ResponseEntity<?> execute(String rawShipment, HttpServletRequest http, boolean create)throws IOException {
        var input=input(http,true);
        var key=uuid(single(http,"Idempotency-Key"));var shipment=uuid(rawShipment);
        var command=new CustomerReturnRequests.Command(shipment,input.parcels(),key);
        var session=sessions.current();
        var saved=create?Optional.of(workflow.request(session,input.organization(),input.facility(),command))
                :workflow.receipt(session,input.organization(),input.facility(),command);
        if(saved.isEmpty())return ResponseEntity.noContent().headers(PublicShipmentTrackingHttp.headers()).build();
        return response(shipment,command.parcels(),saved.orElseThrow());
    }

    private record Input(UUID organization,UUID facility,List<UUID> parcels) {}
    private Input input(HttpServletRequest http,boolean parcelInput)throws IOException {
        requireEnabled();
        if(!http.isSecure()||!Collections.list(http.getHeaders("Origin")).equals(List.of(origin)))
            throw problem(403,"ORIGIN_REJECTED");
        if(http.getQueryString()!=null)throw problem(400,"VALIDATION_FAILED");
        var body=strictObject(http,16384,Set.of()).input();
        boolean business=body.has("organizationId")||body.has("facilityId");
        var expected=new HashSet<>(Set.of("kind"));
        if(parcelInput)expected.add("parcelIds");
        if(business)expected.addAll(Set.of("organizationId","facilityId"));
        if(!body.propertyNames().equals(expected)||!"RETURN".equals(text(body.get("kind"))))
            throw problem(400,"VALIDATION_FAILED");
        UUID organization=business?uuid(text(body.get("organizationId"))):null;
        UUID facility=business?uuid(text(body.get("facilityId"))):null;
        var ids=new ArrayList<UUID>();
        if(parcelInput) {
            var parcels=body.get("parcelIds");
            if(!parcels.isArray()||parcels.isEmpty())throw problem(400,"VALIDATION_FAILED");
            for(var parcel:parcels)ids.add(uuid(text(parcel)));
        }
        return new Input(organization,facility,List.copyOf(ids));
    }

    private ResponseEntity<?> response(UUID shipment,List<UUID> parcels,CustomerReturnRequests.Receipt receipt) {
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(Map.of(
                "shipmentId",shipment,"parcelIds",parcels,"requestId",receipt.request().id(),
                "requestVersion",receipt.request().version(),"receiptId",receipt.receiptId(),"recordedAt",receipt.recordedAt()));
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> failure(RuntimeException failure) {
        if(failure instanceof IdentityCommandFailure)return error(401,"SESSION_INVALID");
        if(failure instanceof SecurityException)return error(404,"RESOURCE_NOT_FOUND");
        if(failure instanceof IllegalArgumentException)return error(400,"VALIDATION_FAILED");
        if("RETURN_KEY_CONFLICT".equals(failure.getMessage()))return error(409,"IDEMPOTENCY_CONFLICT");
        return error(503,"RETURN_SOURCE_UNAVAILABLE");
    }

    @ExceptionHandler(CustomerProfileHttp.HttpProblem.class)
    ResponseEntity<?> invalid(CustomerProfileHttp.HttpProblem failure) {
        return error(failure.status,failure.code);
    }

    private static ResponseEntity<?> error(int status,String code) {
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));
    }
}
