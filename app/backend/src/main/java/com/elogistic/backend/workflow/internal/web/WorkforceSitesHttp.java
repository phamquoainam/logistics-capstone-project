package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.dispatch.api.WorkforceSiteAssignments;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Owning public ports join the issued SYSTEM callback and the same physical commit. */
@RestController @Profile("customer & identity")
public final class WorkforceSitesHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private final ObjectProvider<StaffAdministration> authorities;private final ObjectProvider<WorkforceCommands> commands;private final ObjectProvider<WorkforceQueries> queries;private final WorkforceSiteAssignments assignments;
    public WorkforceSitesHttp(ObjectProvider<StaffAdministration> authorities,ObjectProvider<WorkforceCommands> commands,ObjectProvider<WorkforceQueries> queries,WorkforceSiteAssignments assignments){this.authorities=authorities;this.commands=commands;this.queries=queries;this.assignments=assignments;}
    private StaffAdministration authority(){var value=authorities.getIfAvailable();if(value==null)throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);return value;}
    @GetMapping("/api/v1/admin/workforce/{accountId}/sites") public Map<String,Object> list(@PathVariable String accountId,HttpServletRequest http){
        var authority=authority();return authority.execute(hint(accountId),context->{
            UUID target=id(accountId);var staff=queries.getObject().detail(context,target);noQuery(http);try{if(http.getInputStream().read()!=-1)throw invalid();}catch(IOException unavailable){throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);}
            var access = new WorkforceSiteAssignments.Access(){
                public UUID actorId(){return context.actorId();}public UUID realmId(){return context.realmId();}public UUID operationId(){context.requireCurrent();return null;}public UUID accountId(){context.requireCurrent();return target;}public UUID assignmentId(){context.requireCurrent();return null;}
                public String purpose(){context.requireCurrent();return staff.purpose().name();}public String environment(){return context.environment();}public void requireCurrent(Object resource){authority.requireCurrent(context,resource);}
            };
            var items = assignments.list(access);
            if (!"application/vnd.argopost.workforce-sites.v2+json".equals(http.getHeader("Accept")))
                return Map.of("items", items);
            var candidates = commands.getObject().grantablePermissions(context, staff.purpose());
            return Map.of("items", items, "grantablePermissions", "ACTIVE".equals(staff.accountStatus())
                    ? assignments.supportedPermissions(access, candidates) : List.of());
        });
    }
    @PostMapping("/api/v1/admin/workforce/{accountId}/sites") public ResponseEntity<WorkforceCommands.Receipt> grant(@PathVariable String accountId,HttpServletRequest http){
        return authority().execute(hint(accountId),context->{
            UUID target=id(accountId);queries.getObject().detail(context,target);noQuery(http);long version=version(http);UUID key=id(header(http,"Idempotency-Key"));byte[] body=body(http);
            try{
                JsonNode input=input(body,Set.of("siteId","permission","effectiveFrom","effectiveTo","reason"));UUID site=id(string(input,"siteId",36));String permission=string(input,"permission",32);Instant from=time(string(input,"effectiveFrom",40)),to=time(string(input,"effectiveTo",40));
                var plan=commands.getObject().prepareScope(context,key,new WorkforceCommands.ScopeMutation(target,version,"GRANT_SITE",site,null,permission,from,to,string(input,"reason",500)));
                var grant = new WorkforceSiteAssignments.GrantInput(site,permission,from,to);
                if (!plan.receipt().replayed()) assignments.grant(access(context,plan),grant);
                else if (WorkforceSiteAssignments.receivingStationRequired(permission))
                    assignments.verifyStationReplay(access(context,plan),grant);
                return ResponseEntity.status(201).body(plan.receipt());
            }finally{Arrays.fill(body,(byte)0);}
        });
    }
    @PostMapping("/api/v1/admin/workforce/{accountId}/sites/{grantId}/revoke") public WorkforceCommands.Receipt revoke(@PathVariable String accountId,@PathVariable String grantId,HttpServletRequest http){
        return authority().execute(hint(accountId),context->{
            UUID target=id(accountId);queries.getObject().detail(context,target);noQuery(http);UUID grant=id(grantId),key=id(header(http,"Idempotency-Key"));long version=version(http);byte[] body=body(http);
            try{var input=input(body,Set.of("reason"));var plan=commands.getObject().prepareScope(context,key,new WorkforceCommands.ScopeMutation(target,version,"REVOKE_SITE",null,grant,null,null,null,string(input,"reason",500)));if(!plan.receipt().replayed())assignments.revoke(access(context,plan),version);return plan.receipt();}
            finally{Arrays.fill(body,(byte)0);}
        });
    }
    private static WorkforceSiteAssignments.Access access(StaffAdministration.Context c,WorkforceCommands.ScopePlan plan){return new WorkforceSiteAssignments.Access(){
        public UUID actorId(){return c.actorId();}public UUID realmId(){return c.realmId();}public UUID operationId(){return plan.receipt().operationId();}public UUID accountId(){return plan.receipt().targetId();}public UUID assignmentId(){return plan.assignmentId();}public String purpose(){return plan.purpose().name();}public String environment(){return c.environment();}public void requireCurrent(Object resource){plan.requireCurrent(resource);}
    };}
    private static void noQuery(HttpServletRequest request){if(request.getQueryString()!=null)throw invalid();}
    private static UUID hint(String text){try{return id(text);}catch(StaffAdministration.Failure ignored){return null;}}
    private static UUID id(String text){try{var value=UUID.fromString(text);if(!value.toString().equals(text)||value.equals(new UUID(0,0)))throw invalid();return value;}catch(IllegalArgumentException malformed){throw invalid();}}
    private static String header(HttpServletRequest http,String name){var values=Collections.list(http.getHeaders(name));if(values.size()!=1)throw invalid();return values.getFirst();}
    private static long version(HttpServletRequest http){if(Collections.list(http.getHeaders("If-Match")).isEmpty())throw new StaffAdministration.Failure(PRECONDITION_REQUIRED);String value=header(http,"If-Match");if(!value.matches("\"v[1-9][0-9]{0,18}\""))throw invalid();try{return Long.parseLong(value.substring(2,value.length()-1));}catch(NumberFormatException malformed){throw invalid();}}
    private static byte[] body(HttpServletRequest http){if(!header(http,"Content-Type").split(";",2)[0].equalsIgnoreCase("application/json"))throw invalid();try{byte[] value=http.getInputStream().readNBytes(16385);if(value.length>16384){Arrays.fill(value,(byte)0);throw invalid();}return value;}catch(IOException unavailable){throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);}}
    private static JsonNode input(byte[] body,Set<String> fields){try{var value=JSON.readTree(body);if(value==null||!value.isObject()||!value.propertyNames().equals(fields))throw invalid();return value;}catch(RuntimeException malformed){throw invalid();}}
    private static String string(JsonNode input,String key,int max){var node=input.get(key);if(node==null||!node.isString())throw invalid();String value=node.asString();if(value.isEmpty()||value.length()>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw invalid();return value;}
    private static Instant time(String value){try{if(!value.endsWith("Z"))throw invalid();return Instant.parse(value);}catch(RuntimeException malformed){throw invalid();}}
    private static StaffAdministration.Failure invalid(){return new StaffAdministration.Failure(VALIDATION_FAILED);}
    @ExceptionHandler(Exception.class) public ResponseEntity<Map<String,String>> denied(Exception failure,HttpServletResponse http){
        int status=503;String code="SERVICE_UNAVAILABLE";
        if(failure instanceof StaffAdministration.Failure f){code=f.code().name();status=switch(f.code()){case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case VALIDATION_FAILED->400;case INVALID_ACCOUNT_STATE,IDENTITY_CONFLICT,IDEMPOTENCY_CONFLICT->409;case PRECONDITION_REQUIRED->428;case PRECONDITION_STALE->412;case RATE_LIMITED->429;default->503;};}
        else if(failure instanceof WorkforceSiteAssignments.Failure f){code=f.code().name();status=switch(f.code()){case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case VALIDATION_FAILED->400;case PRECONDITION_STALE->412;case STATE_CONFLICT->409;default->503;};}
        return ResponseEntity.status(status).header("Cache-Control","no-store").body(Map.of("code",code,"message","Request rejected.","requestId",Objects.toString(http.getHeader("X-Request-Id"),"")));
    }
}
