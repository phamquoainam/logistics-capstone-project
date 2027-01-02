package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.StationDeliveryReleaseCommands;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Native realm-specific admission; body never supplies actor/session/authority. */
@RestController @Profile("customer & identity")
public final class StationDeliveryReleaseHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OperationalStaffAdmission ops;
    private final CourierAdmission courier;
    private final StaffRequestContext opsRequests,courierRequests;
    private final StationDeliveryRelease release;
    private final StationDeliveryReleaseCommands commands;
    public StationDeliveryReleaseHttp(OperationalStaffAdmission ops,CourierAdmission courier,
        @Qualifier("operationsRequests") StaffRequestContext opsRequests,@Qualifier("courierRequests") StaffRequestContext courierRequests,
        StationDeliveryRelease release,StationDeliveryReleaseCommands commands) {
        this.ops=ops;this.courier=courier;this.opsRequests=opsRequests;this.courierRequests=courierRequests;this.release=release;this.commands=commands;
    }
    private StationDeliveryRelease.OpsAccess access(OperationalStaffAdmission.Context c) {return new StationDeliveryRelease.OpsAccess(){
        public UUID accountId(){ops.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){ops.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){ops.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){ops.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){ops.requireCurrent(c,resource);}
    };}
    private StationDeliveryRelease.CourierAccess access(CourierAdmission.Context c) {return new StationDeliveryRelease.CourierAccess(){
        public UUID accountId(){courier.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){courier.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){courier.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){courier.requireCurrent(c);return c.requestId();}
        public void requireCurrent(Object resource){courier.requireCurrent(c,resource);}
    };}
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/release")
    public ResponseEntity<StationDeliveryRelease.Workspace> opsDetail(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http) {
        var workspace=safe(()->{var request=opsRequests.current();return ops.execute(request.encodedAccess(),request.requestId(),c->{
            closedRead(http);return release.opsDetail(access(c),uuid(siteId),uuid(assignmentId),StationDeliveryRelease.View::workspace);
        });});return ResponseEntity.ok().header("Cache-Control","no-store").eTag(etag(workspace.load().reference().assignmentVersion())).body(workspace);
    }
    @GetMapping("/api/v1/courier/delivery-assignments/{assignmentId}/release")
    public ResponseEntity<StationDeliveryRelease.Workspace> courierDetail(@PathVariable String assignmentId,HttpServletRequest http) {
        var workspace=safe(()->{var request=courierRequests.current();return courier.execute(request.encodedAccess(),request.requestId(),c->{
            closedRead(http);return release.courierDetail(access(c),uuid(assignmentId),StationDeliveryRelease.View::workspace);
        });});return ResponseEntity.ok().header("Cache-Control","no-store").eTag(etag(workspace.load().reference().assignmentVersion())).body(workspace);
    }
    @PostMapping(value="/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/release/scans",consumes="application/json")
    public ResponseEntity<StationDeliveryRelease.Result> opsScan(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http){return opsCommand(siteId,assignmentId,http,StationDeliveryRelease.Operation.SCAN);}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/release/confirm",consumes="application/json")
    public ResponseEntity<StationDeliveryRelease.Result> opsConfirm(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http){return opsCommand(siteId,assignmentId,http,StationDeliveryRelease.Operation.CONFIRM);}
    @PostMapping(value="/api/v1/courier/delivery-assignments/{assignmentId}/release/scans",consumes="application/json")
    public ResponseEntity<StationDeliveryRelease.Result> courierScan(@PathVariable String assignmentId,HttpServletRequest http){return courierCommand(assignmentId,http,StationDeliveryRelease.Operation.SCAN);}
    @PostMapping(value="/api/v1/courier/delivery-assignments/{assignmentId}/release/confirm",consumes="application/json")
    public ResponseEntity<StationDeliveryRelease.Result> courierConfirm(@PathVariable String assignmentId,HttpServletRequest http){return courierCommand(assignmentId,http,StationDeliveryRelease.Operation.CONFIRM);}
    private ResponseEntity<StationDeliveryRelease.Result> opsCommand(String site,String assignment,HttpServletRequest http,StationDeliveryRelease.Operation operation) {
        return result(safe(()->{var request=opsRequests.current();return ops.execute(request.encodedAccess(),request.requestId(),c->{
            var value=commands.ops(access(c),uuid(site),key(http),command(assignment,http,operation));ops.meaningfulAction(c);return value;
        });}));
    }
    private ResponseEntity<StationDeliveryRelease.Result> courierCommand(String assignment,HttpServletRequest http,StationDeliveryRelease.Operation operation) {
        return result(safe(()->{var request=courierRequests.current();return courier.execute(request.encodedAccess(),request.requestId(),c->{
            var value=commands.courier(access(c),key(http),command(assignment,http,operation));courier.meaningfulAction(c);return value;
        });}));
    }
    private static ResponseEntity<StationDeliveryRelease.Result> result(StationDeliveryRelease.Result value){return ResponseEntity.ok().header("Cache-Control","no-store").eTag(etag(value.receipt().assignmentVersion())).body(value);}
    private static String etag(long value){return "\""+value+"\"";}
    private static <T>T safe(Supplier<T> work) {
        try{return work.get();}
        catch(IdentityCommandFailure failure){throw problem(401,"SESSION_INVALID");}
        catch(StationDeliveryRelease.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case RELEASE_UNAVAILABLE->503;
        },failure.code().name());}
        catch(DeliveryAssignments.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;
            case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case ASSIGNMENT_UNAVAILABLE->503;
        },failure.code().name());}
        catch(DestinationDeliveryFacts.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case ELIGIBILITY_UNAVAILABLE->503;
        },failure.code().name());}
        catch(org.springframework.dao.DataAccessException|IllegalStateException failure){throw problem(503,"RELEASE_UNAVAILABLE");}
    }
    private static StationDeliveryRelease.Command command(String assignment,HttpServletRequest http,StationDeliveryRelease.Operation operation) {
        long expected=expected(http);JsonNode body=body(http,operation==StationDeliveryRelease.Operation.SCAN?Set.of("parcelId","shipmentId","barcode"):Set.of("loadChecked"));
        var reference=new StationDeliveryRelease.Reference(uuid(assignment),expected);
        if(operation==StationDeliveryRelease.Operation.SCAN) {
            var barcode=body.get("barcode");if(!barcode.isString()||!barcode.asString().matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
            return new StationDeliveryRelease.Command(reference,operation,new StationDeliveryRelease.Scan(new StationParcelReads.Binding(uuid(body.get("parcelId")),uuid(body.get("shipmentId"))),barcode.asString()),null);
        }
        var checked=body.get("loadChecked");if(!checked.isBoolean()||!checked.asBoolean())throw problem(400,"VALIDATION_FAILED");
        return new StationDeliveryRelease.Command(reference,operation,null,true);
    }
    private static void closedRead(HttpServletRequest http) {
        try {if(!http.getParameterMap().isEmpty()||http.getHeader("Transfer-Encoding")!=null||http.getInputStream().read()!=-1)throw problem(400,"VALIDATION_FAILED");}
        catch(IOException failure){throw problem(503,"RELEASE_UNAVAILABLE");}
    }
    private static JsonNode body(HttpServletRequest http,Set<String> fields) {
        return body(http, fields, "RELEASE_UNAVAILABLE");
    }
    static JsonNode body(HttpServletRequest http, Set<String> fields, String unavailable) {
        return body(http,fields,Set.of(),unavailable);
    }
    static JsonNode body(HttpServletRequest http, Set<String> fields, Set<String> optional, String unavailable) {
        if(!http.getParameterMap().isEmpty())throw problem(400,"VALIDATION_FAILED");byte[] bytes;
        try{bytes=http.getInputStream().readNBytes(65537);}catch(IOException failure){throw problem(503,unavailable);}
        if(bytes.length==0||bytes.length>65536)throw problem(400,"VALIDATION_FAILED");JsonNode value;
        try{value=JSON.readTree(bytes);}catch(RuntimeException failure){throw problem(400,"VALIDATION_FAILED");}
        if(value==null||!value.isObject()||!value.propertyNames().containsAll(fields)
                ||value.propertyNames().stream().anyMatch(k->!fields.contains(k)&&!optional.contains(k)))throw problem(400,"VALIDATION_FAILED");return value;
    }
    static UUID key(HttpServletRequest http){String value=single(http,"Idempotency-Key");if(value==null)throw problem(400,"VALIDATION_FAILED");return uuid(value);}
    static long expected(HttpServletRequest http){String value=single(http,"If-Match");if(value==null)throw problem(428,"PRECONDITION_REQUIRED");
        if(!value.matches("\"[1-9][0-9]{0,15}\""))throw problem(400,"VALIDATION_FAILED");long version=Long.parseLong(value.substring(1,value.length()-1));if(version>9007199254740991L)throw problem(400,"VALIDATION_FAILED");return version;}
    private static String single(HttpServletRequest http,String header){var values=Collections.list(http.getHeaders(header));if(values.size()>1)throw problem(400,"VALIDATION_FAILED");return values.isEmpty()?null:values.getFirst();}
    static UUID uuid(JsonNode value){if(value==null||!value.isString())throw problem(400,"VALIDATION_FAILED");return uuid(value.asString());}
    private static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException failure){throw problem(400,"VALIDATION_FAILED");}}
}
