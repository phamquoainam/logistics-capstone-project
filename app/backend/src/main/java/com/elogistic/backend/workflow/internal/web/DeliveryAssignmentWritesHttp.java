package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DestinationDeliveryFacts;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.StationParcelReads;
import com.elogistic.backend.workflow.internal.DeliveryAssignmentCommands;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@Profile("customer & identity")
public final class DeliveryAssignmentWritesHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OperationalStaffAdmission admission;
    private final StaffRequestContext requests;
    private final DeliveryAssignmentCommands commands;
    public DeliveryAssignmentWritesHttp(OperationalStaffAdmission admission,
            @Qualifier("operationsRequests") StaffRequestContext requests,DeliveryAssignmentCommands commands){
        this.admission=admission;this.requests=requests;this.commands=commands;
    }
    private DeliveryAssignments.OpsAccess access(OperationalStaffAdmission.Context context){
        return new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){admission.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){admission.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){admission.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){admission.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object actual){admission.requireCurrent(context,actual);}
        };
    }
    private ResponseEntity<DeliveryAssignments.Result> execute(int status,Function<OperationalStaffAdmission.Context,DeliveryAssignments.Result> work){
        var request=requests.current();
        try{
            var result=admission.execute(request.encodedAccess(),request.requestId(),context->{
                var value=work.apply(context);admission.meaningfulAction(context);return value;
            });
            return ResponseEntity.status(status).header("Cache-Control","no-store")
                .eTag("\""+result.assignment().version()+"\"").body(result);
        }catch(IdentityCommandFailure failure){throw problem(401,"SESSION_INVALID");}
        catch(DeliveryAssignments.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;case ASSIGNMENT_UNAVAILABLE->503;
        },failure.code().name());}
        catch(DestinationDeliveryFacts.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case ELIGIBILITY_UNAVAILABLE->503;
        },failure.code().name());}
        catch(org.springframework.dao.DataAccessException|IllegalStateException failure){throw problem(503,"ASSIGNMENT_UNAVAILABLE");}
    }
    @PostMapping(value="/api/v1/ops/sites/{siteId}/delivery-assignments",consumes="application/json")
    public ResponseEntity<DeliveryAssignments.Result> create(@PathVariable String siteId,HttpServletRequest http){
        return execute(201,context->{
            if(http.getHeader("If-Match")!=null)throw problem(400,"VALIDATION_FAILED");
            var body=body(http,Set.of("courierId","items"));
            var rows=body.get("items");if(!rows.isArray()||rows.isEmpty())throw problem(400,"VALIDATION_FAILED");
            var items=new ArrayList<DeliveryAssignments.Item>();
            for(var row:rows){
                closed(row,Set.of("parcelId","shipmentId","custodyVersion"));
                var version=row.get("custodyVersion");
                if(!version.isIntegralNumber()||!version.canConvertToLong()||version.longValue()<1||version.longValue()>9007199254740991L)throw problem(400,"VALIDATION_FAILED");
                items.add(new DeliveryAssignments.Item(new StationParcelReads.Binding(uuid(row.get("parcelId")),uuid(row.get("shipmentId"))),version.longValue()));
            }
            return commands.execute(access(context),uuid(siteId),key(http),new DeliveryAssignments.Create(uuid(body.get("courierId")),items));
        });
    }
    @PostMapping(value="/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/reassign",consumes="application/json")
    public ResponseEntity<DeliveryAssignments.Result> reassign(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http){
        return execute(200,context->{
            var body=body(http,Set.of("courierId"));
            return commands.execute(access(context),uuid(siteId),key(http),new DeliveryAssignments.Reassign(uuid(assignmentId),expected(http),uuid(body.get("courierId"))));
        });
    }
    @PostMapping(value="/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}/revoke",consumes="application/json")
    public ResponseEntity<DeliveryAssignments.Result> revoke(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http){
        return execute(200,context->{
            body(http,Set.of());
            return commands.execute(access(context),uuid(siteId),key(http),new DeliveryAssignments.Revoke(uuid(assignmentId),expected(http)));
        });
    }
    private static JsonNode body(HttpServletRequest http,Set<String> fields){
        if(!http.getParameterMap().isEmpty())throw problem(400,"VALIDATION_FAILED");
        byte[] bytes;try{bytes=http.getInputStream().readNBytes(65537);}catch(IOException failure){throw problem(503,"ASSIGNMENT_UNAVAILABLE");}
        if(bytes.length==0||bytes.length>65536)throw problem(400,"VALIDATION_FAILED");
        JsonNode body;try{body=JSON.readTree(bytes);}catch(RuntimeException failure){throw problem(400,"VALIDATION_FAILED");}
        closed(body,fields);return body;
    }
    private static void closed(JsonNode node,Set<String> fields){
        if(node==null||!node.isObject()||!fields.equals(node.propertyNames()))throw problem(400,"VALIDATION_FAILED");
    }
    private static UUID key(HttpServletRequest http){
        String value=http.getHeader("Idempotency-Key");if(value==null)throw problem(400,"VALIDATION_FAILED");return uuid(value);
    }
    private static long expected(HttpServletRequest http){
        String value=http.getHeader("If-Match");if(value==null)throw problem(428,"PRECONDITION_REQUIRED");
        if(!value.matches("\"[1-9][0-9]{0,15}\""))throw problem(400,"VALIDATION_FAILED");
        long version=Long.parseLong(value.substring(1,value.length()-1));if(version>9007199254740991L)throw problem(400,"VALIDATION_FAILED");return version;
    }
    private static UUID uuid(JsonNode node){if(node==null||!node.isString())throw problem(400,"VALIDATION_FAILED");return uuid(node.asString());}
    private static UUID uuid(String value){
        try{var id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}
        catch(IllegalArgumentException failure){throw problem(400,"VALIDATION_FAILED");}
    }
}
