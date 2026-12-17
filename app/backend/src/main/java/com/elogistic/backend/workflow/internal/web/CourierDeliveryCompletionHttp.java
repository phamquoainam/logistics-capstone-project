package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.platform.api.*;
import com.elogistic.backend.workflow.internal.CourierDeliveryCompletionCommands;
import com.elogistic.backend.workflow.internal.CourierPodInspection;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Original native admission on every DB phase. Raw image/AV/private I/O takes
 * place after the permit transaction commits, before fresh acceptance admission. */
@RestController @Profile("customer & identity")
public final class CourierDeliveryCompletionHttp {
    private static final String ROOT="/api/v1/courier/delivery-assignments/{assignmentId}/parcels/{parcelId}";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final CourierAdmission courier;
    private final StaffRequestContext requests;
    private final CourierDeliveryCompletionCommands commands;
    private final CourierPodInspection inspection;
    private final String environment;
    public CourierDeliveryCompletionHttp(CourierAdmission courier,@Qualifier("courierRequests") StaffRequestContext requests,
            CourierDeliveryCompletionCommands commands,CourierPodInspection inspection,Environment environment) {
        this.courier=courier;this.requests=requests;this.commands=commands;this.inspection=inspection;
        this.environment=environment.getProperty("shipping.pilot.environment","DISABLED");
    }
    static CourierDeliveryCompletionCommands.Access access(CourierAdmission courier, CourierAdmission.Context c, String environment){return new CourierDeliveryCompletionCommands.Access(){
        public UUID accountId(){courier.requireCurrent(c);return c.actor().accountId();}
        public UUID sessionId(){courier.requireCurrent(c);return c.sessionId();}
        public long securityVersion(){courier.requireCurrent(c);return c.actor().securityVersion();}
        public UUID requestId(){courier.requireCurrent(c);return c.requestId();}
        public String environment(){courier.requireCurrent(c);return environment;}
        public void requireCurrent(Object resource){courier.requireCurrent(c,resource);}
    };}
    private <T>T admitted(StaffRequestContext.Request request,boolean meaningful,Function<CourierDeliveryCompletionCommands.Access,T> work){
        return courier.execute(request.encodedAccess(),request.requestId(),c->{
            T value=work.apply(access(courier,c,environment));if(meaningful)courier.meaningfulAction(c);return value;
        });
    }
    @GetMapping(ROOT + "/delivery")
    public ResponseEntity<?> detail(@PathVariable String assignmentId, @PathVariable String parcelId, HttpServletRequest http) {
        return safe(() -> admitted(requests.current(), false, access -> {
            var keys = http.getParameterMap().keySet();
            boolean destination = keys.equals(Set.of("shipmentId", "assignmentVersion", "view"));
            if (destination ? !"destination".equals(parameter(http, "view"))
                    : !keys.equals(Set.of("shipmentId", "assignmentVersion"))) throw problem(400, "VALIDATION_FAILED");
            noBody(http);
            var reference = new CourierDeliveryCompletions.Reference(uuid(assignmentId), number(parameter(http, "assignmentVersion")));
            var binding = new StationParcelReads.Binding(uuid(parcelId), uuid(parameter(http, "shipmentId")));
            if (destination) return response(commands.destination(access, reference, binding), value -> value.detail().completionVersion());
            return response(commands.detail(access, reference, binding), CourierDeliveryCompletions.NativeDetail::completionVersion);
        }));
    }
    @PostMapping(value=ROOT+"/pod-reservations",consumes="application/json")
    public ResponseEntity<CourierDeliveryCompletions.NativeReservation> reserve(@PathVariable String assignmentId,@PathVariable String parcelId,HttpServletRequest http){
        return response(safe(()->admitted(requests.current(),true,a->{
            UUID key=key(http);long version=expected(http);var body=body(http,Set.of("shipmentId","assignmentVersion","mime","bytes","sha256"));
            var content=new CourierDeliveryCompletions.Content(text(body.get("mime")),integer(body.get("bytes")),text(body.get("sha256")));
            return commands.reserve(a,reference(assignmentId,body),binding(parcelId,body),version,key,content);
        })),v->v.receipt().committedVersion());
    }
    @PostMapping(value=ROOT+"/delivered",consumes="application/json")
    public ResponseEntity<CourierDeliveryCompletions.NativeCompletion> complete(@PathVariable String assignmentId,@PathVariable String parcelId,HttpServletRequest http){
        return response(safe(()->admitted(requests.current(),true,a->{
            UUID key=key(http);long version=expected(http);var body=body(http,Set.of("shipmentId","assignmentVersion","podId","delivered"));
            if(!body.get("delivered").isBoolean()||!body.get("delivered").asBoolean())throw problem(400,"VALIDATION_FAILED");
            return commands.complete(a,reference(assignmentId,body),binding(parcelId,body),version,key,uuid(text(body.get("podId"))),true);
        })),v->v.detail().completionVersion());
    }
    private record Upload(CourierDeliveryCompletions.ReservationBinding original,UUID key,long version,String mime){}
    @PutMapping(value=ROOT+"/pod/{podId}",consumes={"image/jpeg","image/png"})
    public ResponseEntity<CourierDeliveryCompletions.NativeAcceptedPod> upload(@PathVariable String assignmentId,@PathVariable String parcelId,@PathVariable String podId,HttpServletRequest http){
        return response(safe(()->{
            var request=requests.current();
            // Discovery must finish its original native TX before opening pending/released.
            Upload upload=admitted(request,false,a->{
                noQuery(http);UUID key=key(http);long version=expected(http);
                String mime=single(http,"Content-Type");
                if(!Set.of("image/jpeg","image/png").contains(mime==null?"":mime)||http.getContentLengthLong()>CourierDeliveryCompletions.MAX_BYTES)throw problem(400,"VALIDATION_FAILED");
                return new Upload(commands.reservationBinding(a,uuid(assignmentId),uuid(parcelId),uuid(podId)),key,version,mime);
            });
            var permit=admitted(request,false,a->commands.uploadPermit(a,upload.original(),upload.version()));
            // The opaque permit rechecks the original current reservation and native
            // authority before/outside I/O. No client object/CLEAN/path is accepted.
            if(!permit.expectedContent().mime().equals(upload.mime()))throw problem(400,"VALIDATION_FAILED");
            CourierDeliveryCompletions.InspectedPod inspected;
            try {inspected=inspection.inspect(permit,http.getInputStream());}
            catch(IOException failure){throw problem(503,"SOURCE_UNAVAILABLE");}
            return admitted(request,true,a->commands.accept(a,upload.original(),upload.version(),upload.key(),permit,inspected));
        }),v->v.completionVersion());
    }
    private static <T>ResponseEntity<T> response(T value,java.util.function.ToLongFunction<T> version){
        return ResponseEntity.ok().header("Cache-Control","no-store").eTag("\""+version.applyAsLong(value)+"\"").body(value);
    }
    private static <T>T safe(Supplier<T> work){
        try{return work.get();}
        catch(IdentityCommandFailure failure){throw problem(401,"SESSION_INVALID");}
        catch(CourierDeliveryCompletions.Failure failure){throw problem(switch(failure.code()){
            case SOURCE_UNAVAILABLE->503;case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;
        },failure.code().name());}
        catch(StationDeliveryRelease.Failure failure){throw problem(switch(failure.code()){
            case RELEASE_UNAVAILABLE->503;case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case SESSION_INVALID->401;
        },failure.code().name());}
        catch(PrivateEvidenceStore.Rejected|PrivateEvidenceScreening.Rejected failure){throw problem(422,"POD_REJECTED");}
        catch(PrivateEvidenceStore.Unavailable|PrivateEvidenceScreening.Unavailable failure){throw problem(503,"SOURCE_UNAVAILABLE");}
        catch(IllegalArgumentException failure){throw problem(400,"VALIDATION_FAILED");}
        catch(org.springframework.dao.DataAccessException|IllegalStateException failure){throw problem(503,"SOURCE_UNAVAILABLE");}
    }
    private static CourierDeliveryCompletions.Reference reference(String assignment,JsonNode body){return new CourierDeliveryCompletions.Reference(uuid(assignment),integer(body.get("assignmentVersion")));}
    private static StationParcelReads.Binding binding(String parcel,JsonNode body){return new StationParcelReads.Binding(uuid(parcel),uuid(text(body.get("shipmentId"))));}
    private static String parameter(HttpServletRequest http,String name){var values=http.getParameterValues(name);if(values==null||values.length!=1)throw problem(400,"VALIDATION_FAILED");return values[0];}
    private static void noQuery(HttpServletRequest http){if(!http.getParameterMap().isEmpty())throw problem(400,"VALIDATION_FAILED");}
    private static void noBody(HttpServletRequest http){try{if(http.getHeader("Transfer-Encoding")!=null||http.getInputStream().read()!=-1)throw problem(400,"VALIDATION_FAILED");}catch(IOException e){throw problem(503,"SOURCE_UNAVAILABLE");}}
    static JsonNode body(HttpServletRequest http,Set<String> fields){
        noQuery(http);byte[] bytes;
        try{bytes=http.getInputStream().readNBytes(65537);}catch(IOException e){throw problem(503,"SOURCE_UNAVAILABLE");}
        if(bytes.length==0||bytes.length>65536)throw problem(400,"VALIDATION_FAILED");JsonNode value;
        try{value=JSON.readTree(bytes);}catch(RuntimeException e){throw problem(400,"VALIDATION_FAILED");}
        if(value==null||!value.isObject()||!value.propertyNames().equals(fields))throw problem(400,"VALIDATION_FAILED");return value;
    }
    static String text(JsonNode node){if(node==null||!node.isString())throw problem(400,"VALIDATION_FAILED");return node.asString();}
    static long integer(JsonNode node){if(node==null||!node.isIntegralNumber()||!node.canConvertToLong()||node.longValue()<1||node.longValue()>9007199254740991L)throw problem(400,"VALIDATION_FAILED");return node.longValue();}
    private static long number(String value){
        if(value==null||!value.matches("[1-9][0-9]{0,15}"))throw problem(400,"VALIDATION_FAILED");
        long result=Long.parseLong(value);if(result>9007199254740991L)throw problem(400,"VALIDATION_FAILED");return result;
    }
    static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException e){throw problem(400,"VALIDATION_FAILED");}}
    private static String single(HttpServletRequest http,String name){var values=Collections.list(http.getHeaders(name));if(values.size()>1)throw problem(400,"VALIDATION_FAILED");return values.isEmpty()?null:values.getFirst();}
    static UUID key(HttpServletRequest http){String value=single(http,"Idempotency-Key");if(value==null)throw problem(400,"VALIDATION_FAILED");return uuid(value);}
    static long expected(HttpServletRequest http){String value=single(http,"If-Match");if(value==null)throw problem(428,"PRECONDITION_REQUIRED");if(!value.matches("\"[1-9][0-9]{0,15}\""))throw problem(400,"VALIDATION_FAILED");return number(value.substring(1,value.length()-1));}
}
