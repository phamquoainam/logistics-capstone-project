package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.ReturnHandovers;
import com.elogistic.backend.dispatch.api.ReturnHandovers.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.ReturnHandoverWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Isolated TEST only. Customer confirms physical receipt; independent Operations completes it.
 * These handlers neither appoint a recipient nor approve a Return or select its route. */
@RestController
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public final class ReturnHandoverHttp {
    private final ReturnHandoverWorkflow workflow;
    private final CustomerRequestContext customers;
    private final StaffRequestContext operations;
    private final Environment environment;
    private final String origin;
    public ReturnHandoverHttp(ReturnHandoverWorkflow workflow,CustomerRequestContext customers,
            @Qualifier("operationsRequests") StaffRequestContext operations,Environment environment) {
        this.workflow=workflow;this.customers=customers;this.operations=operations;this.environment=environment;
        origin=environment.getRequiredProperty("identity.security.origin");enabled();
    }
    private void enabled() {
        if(!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                || !environment.getProperty("shipping.pilot.return-handover-enabled",Boolean.class,false))
            throw problem(503,"RETURN_SOURCE_UNAVAILABLE");
    }
    private enum Operation { CURRENT, CONFIRM, RECEIPT }

    @PostMapping("/api/v1/customer/returns/{returnId}/current")
    public ResponseEntity<?> recipientCurrent(@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(returnId,null,request,Operation.CURRENT);
    }
    @PostMapping("/api/v1/customer/returns/{returnId}/confirm")
    public ResponseEntity<?> recipientConfirm(@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(returnId,null,request,Operation.CONFIRM);
    }
    @PostMapping("/api/v1/customer/returns/{returnId}/receipt")
    public ResponseEntity<?> recipientReceipt(@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(returnId,null,request,Operation.RECEIPT);
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/current")
    public ResponseEntity<?> stationCurrent(@PathVariable String returnId,@PathVariable String siteId,HttpServletRequest request)throws IOException {
        return execute(returnId,siteId,request,Operation.CURRENT);
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/complete")
    public ResponseEntity<?> stationComplete(@PathVariable String returnId,@PathVariable String siteId,HttpServletRequest request)throws IOException {
        return execute(returnId,siteId,request,Operation.CONFIRM);
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/receipt")
    public ResponseEntity<?> stationReceipt(@PathVariable String returnId,@PathVariable String siteId,HttpServletRequest request)throws IOException {
        return execute(returnId,siteId,request,Operation.RECEIPT);
    }
    private ResponseEntity<?> execute(String action,String site,HttpServletRequest request,Operation operation)throws IOException {
        enabled();
        if(!request.isSecure() || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin)))
            throw problem(403,"ORIGIN_REJECTED");
        if(request.getQueryString()!=null)throw problem(400,"VALIDATION_FAILED");
        var fields=new HashSet<>(Set.of("returnVersion","shipmentId","stationVersion","parcelIds"));
        if(site==null)fields.add("stationId");
        if(operation!=Operation.CURRENT) {
            fields.addAll(Set.of("sourceDigest","acknowledged"));
            if(site!=null)fields.add("confirmationId");
        } else if(request.getHeader("Idempotency-Key")!=null)throw problem(400,"VALIDATION_FAILED");
        var body=strictObject(request,16384,Set.of()).input();
        if(operation==Operation.CURRENT && body.propertyNames().equals(Set.of("shipmentId"))) {
            var shipment=uuid(text(body.get("shipmentId")));var returnId=uuid(action);
            var current=site==null?workflow.recipientCurrent(customers.current(),returnId,shipment)
                    :workflow.stationCurrent(operations.current(),uuid(site),returnId,shipment);
            if(current==null || !returnId.equals(current.selected().action())
                    || !shipment.equals(current.selected().shipment())
                    || site!=null && !uuid(site).equals(current.selected().station()))throw unavailable();
            return current(current);
        }
        fields(body,fields);
        var parcels=body.get("parcelIds");
        if(!parcels.isArray() || parcels.isEmpty())throw problem(400,"VALIDATION_FAILED");
        var ids=new ArrayList<UUID>();for(var parcel:parcels)ids.add(uuid(text(parcel)));
        var selection=new Selection(uuid(action),number(body.get("returnVersion")),uuid(text(body.get("shipmentId"))),
                uuid(site==null?text(body.get("stationId")):site),number(body.get("stationVersion")),ids);
        if(operation==Operation.CURRENT) {
            var current=site==null?workflow.recipientCurrent(customers.current(),selection)
                    :workflow.stationCurrent(operations.current(),selection);
            if(current==null || !selection.equals(current.selected()))throw unavailable();
            return current(current);
        }
        if(!body.get("acknowledged").isBoolean())throw problem(400,"VALIDATION_FAILED");
        var command=new Command(uuid(single(request,"Idempotency-Key")),selection,text(body.get("sourceDigest")),
                body.get("acknowledged").asBoolean(),site==null?null:uuid(text(body.get("confirmationId"))));
        Optional<Receipt> saved;
        if(site==null) {
            var actor=customers.current();
            saved=operation==Operation.RECEIPT?workflow.recipientReceipt(actor,command):Optional.of(workflow.confirmRecipient(actor,command));
        } else {
            var actor=operations.current();
            saved=operation==Operation.RECEIPT?workflow.handoverReceipt(actor,command):Optional.of(workflow.completeHandover(actor,command));
        }
        if(saved.isEmpty())return ResponseEntity.noContent().headers(PublicShipmentTrackingHttp.headers()).build();
        var value=saved.orElseThrow();if(!selection.equals(value.selected()))throw unavailable();
        return ok(new ReceiptView(selection.action(),selection.actionVersion(),selection.shipment(),selection.station(),
                selection.stationVersion(),selection.parcels(),value.confirmation(),value.confirmedAt(),value.receipt(),
                value.handedOverAt(),value.stage()));
    }
    private record CurrentView(UUID returnId,long returnVersion,UUID shipmentId,UUID stationId,long stationVersion,
            List<UUID> parcelIds,String sourceDigest,UUID confirmationId,UUID handoverReceiptId,Stage stage,
            boolean canConfirmRecipient,boolean canCompleteHandover) {}
    private record ReceiptView(UUID returnId,long returnVersion,UUID shipmentId,UUID stationId,long stationVersion,
            List<UUID> parcelIds,UUID confirmationId,Instant confirmedAt,UUID handoverReceiptId,Instant handedOverAt,Stage stage) {}
    private static ResponseEntity<?> current(Current current) {
        var selection=current.selected();
        return ok(new CurrentView(selection.action(),selection.actionVersion(),selection.shipment(),selection.station(),
                selection.stationVersion(),selection.parcels(),current.sourceDigest(),current.confirmation(),current.receipt(),
                current.stage(),current.canConfirmRecipient(),current.canCompleteHandover()));
    }
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(value);}
    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");}

    @ExceptionHandler(CustomerProfileHttp.HttpProblem.class)
    ResponseEntity<?> invalid(CustomerProfileHttp.HttpProblem failure){return error(failure.status,failure.code);}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> failure(RuntimeException failure) {
        if(failure instanceof IdentityCommandFailure)return error(401,"SESSION_INVALID");
        if(failure instanceof SecurityException)return error(404,"RESOURCE_NOT_FOUND");
        if(failure instanceof IllegalArgumentException)return error(400,"VALIDATION_FAILED");
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql) {
            var message=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
            return switch(message) {
                case "ERROR: SESSION_INVALID" -> error(401,"SESSION_INVALID");
                case "ERROR: RETURN_ADMISSION_REQUIRED", "ERROR: RETURN_AUTHORITY_REQUIRED",
                     "ERROR: RETURN_RECIPIENT_REQUIRED", "ERROR: RETURN_RECIPIENT_REVOKED" -> error(404,"RESOURCE_NOT_FOUND");
                case "ERROR: RETURN_COMMAND_BINDING_CONFLICT" -> error(409,"IDEMPOTENCY_CONFLICT");
                default -> error(503,"RETURN_SOURCE_UNAVAILABLE");
            };
        }
        return error(503,"RETURN_SOURCE_UNAVAILABLE");
    }
    private static ResponseEntity<?> error(int status,String code) {
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));
    }
}
