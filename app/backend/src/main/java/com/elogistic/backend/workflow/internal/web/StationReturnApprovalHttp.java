package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.workflow.internal.StationReturnApprovalWorkflow;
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

/** Independent case approval only. Does not assign a duty, plan a Trip or transfer custody. */
@RestController
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public final class StationReturnApprovalHttp {
    private final StationReturnApprovalWorkflow workflow;
    private final StaffRequestContext operations;
    private final Environment environment;
    private final String origin;
    public StationReturnApprovalHttp(StationReturnApprovalWorkflow workflow,
            @Qualifier("operationsRequests")StaffRequestContext operations,Environment environment) {
        this.workflow=workflow;this.operations=operations;this.environment=environment;
        origin=environment.getRequiredProperty("identity.security.origin");
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/approval-current")
    public ResponseEntity<?> current(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(siteId,returnId,request,"CURRENT");
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/approve")
    public ResponseEntity<?> approve(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(siteId,returnId,request,"APPROVE");
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/approval-receipt")
    public ResponseEntity<?> receipt(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(siteId,returnId,request,"RECEIPT");
    }
    private ResponseEntity<?> execute(String siteId,String returnId,HttpServletRequest request,String operation)throws IOException {
        if(!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout"))
                || !environment.getProperty("shipping.pilot.return-handover-enabled",Boolean.class,false))throw problem(503,"RETURN_SOURCE_UNAVAILABLE");
        if(!request.isSecure() || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin)))throw problem(403,"ORIGIN_REJECTED");
        if(request.getQueryString()!=null)throw problem(400,"VALIDATION_FAILED");
        boolean current="CURRENT".equals(operation);
        var body=strictObject(request,512,Set.of()).input();
        fields(body,current?Set.of("requestVersion"):Set.of("requestVersion","acknowledged"));
        if(number(body.get("requestVersion"))!=1)throw problem(400,"VALIDATION_FAILED");
        if(current && request.getHeader("Idempotency-Key")!=null
                || !current && (!body.get("acknowledged").isBoolean() || !body.get("acknowledged").asBoolean()))throw problem(400,"VALIDATION_FAILED");
        var action=new Revision(uuid(returnId),1);var station=uuid(siteId);
        var actor=operations.current();
        Optional<ReturnApprovals.Receipt> saved;
        if(current)saved=workflow.current(actor,station,action);
        else {
            var command=new ReturnApprovals.Command(action,uuid(single(request,"Idempotency-Key")));
            saved="APPROVE".equals(operation)?Optional.of(workflow.approve(actor,station,command)):workflow.receipt(actor,station,command);
        }
        if(saved.isEmpty())return current?ok(new View(action.id(),1,"REQUESTED",null,null))
                :ResponseEntity.noContent().headers(PublicShipmentTrackingHttp.headers()).build();
        var receipt=saved.orElseThrow();
        if(!action.id().equals(receipt.authorization().id()) || receipt.authorization().version()!=2)throw new IllegalStateException("RETURN_SOURCE_UNAVAILABLE");
        return ok(new View(action.id(),2,"APPROVED",receipt.receiptId(),receipt.decidedAt()));
    }
    private record View(UUID returnId,long returnVersion,String status,UUID receiptId,Instant decidedAt) {}
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(value);}
    @ExceptionHandler(CustomerProfileHttp.HttpProblem.class)
    ResponseEntity<?> invalid(CustomerProfileHttp.HttpProblem failure){return error(failure.status,failure.code);}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> failure(RuntimeException failure) {
        if(failure instanceof IdentityCommandFailure)return error(401,"SESSION_INVALID");
        if(failure instanceof SecurityException)return error(404,"RESOURCE_NOT_FOUND");
        if(failure instanceof IllegalArgumentException)return error(400,"VALIDATION_FAILED");
        if("RETURN_KEY_CONFLICT".equals(failure.getMessage()))return error(409,"IDEMPOTENCY_CONFLICT");
        for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof SQLException sql && "42501".equals(sql.getSQLState()))return error(404,"RESOURCE_NOT_FOUND");
        return error(503,"RETURN_SOURCE_UNAVAILABLE");
    }
    private static ResponseEntity<?> error(int status,String code){
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));
    }
}
