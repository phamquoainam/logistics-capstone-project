package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignmentCandidates;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.DeliveryAssignmentLoadReads;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Native audiences remain separate. The owning source enforces current finite Site scope. */
@RestController
@Profile("customer & identity")
public final class DeliveryAssignmentReadsHttp {
    private final OperationalStaffAdmission ops;
    private final CourierAdmission courier;
    private final StaffRequestContext opsRequests,courierRequests;
    private final DeliveryAssignments assignments;
    private final DeliveryAssignmentCandidates candidates;
    private final DeliveryAssignmentLoadReads loads;
    public DeliveryAssignmentReadsHttp(OperationalStaffAdmission ops,CourierAdmission courier,
            @Qualifier("operationsRequests") StaffRequestContext opsRequests,
            @Qualifier("courierRequests") StaffRequestContext courierRequests,
            DeliveryAssignments assignments,DeliveryAssignmentLoadReads loads,DeliveryAssignmentCandidates candidates){
        this.ops=ops;this.courier=courier;this.opsRequests=opsRequests;this.courierRequests=courierRequests;
        this.assignments=assignments;this.loads=loads;
        this.candidates=candidates;
    }
    private DeliveryAssignments.OpsAccess access(OperationalStaffAdmission.Context context){
        return new DeliveryAssignments.OpsAccess(){
            public UUID accountId(){ops.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){ops.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){ops.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){ops.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object actual){ops.requireCurrent(context,actual);}
        };
    }
    private DeliveryAssignments.CourierAccess access(CourierAdmission.Context context){
        return courierAccess(courier, context);
    }
    static DeliveryAssignments.CourierAccess courierAccess(CourierAdmission courier, CourierAdmission.Context context){
        return new DeliveryAssignments.PickupLeader(){
            public java.util.Optional<String> pickupMemberName(Object resource, UUID member) {
                return courier.pickupMemberName(context, resource, member,
                        com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged::new);
            }
            public UUID accountId(){courier.requireCurrent(context);return context.actor().accountId();}
            public UUID sessionId(){courier.requireCurrent(context);return context.sessionId();}
            public long securityVersion(){courier.requireCurrent(context);return context.actor().securityVersion();}
            public UUID requestId(){courier.requireCurrent(context);return context.requestId();}
            public void requireCurrent(Object actual){courier.requireCurrent(context,actual);}
        };
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-assignments")
    public ResponseEntity<DeliveryAssignments.Page> opsList(@PathVariable String siteId,HttpServletRequest http){
        return safe(()->{
            var request=opsRequests.current();return ops.execute(request.encodedAccess(),request.requestId(),context->{
                closed(http,Set.of("after","limit"));
                return assignments.list(access(context),uuid(siteId),optional(http.getParameter("after")),limit(http.getParameter("limit")));
            });
        });
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-assignments/{assignmentId}")
    public ResponseEntity<DeliveryAssignmentLoadReads.Load> opsDetail(@PathVariable String siteId,@PathVariable String assignmentId,HttpServletRequest http){
        return safe(()->{
            var request=opsRequests.current();return ops.execute(request.encodedAccess(),request.requestId(),context->{
                closed(http,Set.of());return loads.ops(access(context),uuid(siteId),uuid(assignmentId));
            });
        });
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/delivery-assignment-candidates")
    public ResponseEntity<DeliveryAssignments.CandidatesPage> candidates(@PathVariable String siteId,HttpServletRequest http){
        return safe(()->{
            var request=opsRequests.current();return ops.execute(request.encodedAccess(),request.requestId(),context->{
                closed(http,Set.of("after","limit"));
                var result=candidates.list(access(context),uuid(siteId),optional(http.getParameter("after")),limit(http.getParameter("limit")));
                return new DeliveryAssignments.CandidatesPage(result.items().stream()
                    .map(item->new DeliveryAssignments.Candidate(item.accountId(),item.displayName())).toList(),result.nextAfter());
            });
        });
    }
    @GetMapping("/api/v1/courier/delivery-assignments")
    public ResponseEntity<DeliveryAssignments.Page> courierList(HttpServletRequest http){
        return safe(()->{
            var request=courierRequests.current();return courier.execute(request.encodedAccess(),request.requestId(),context->{
                closed(http,Set.of("after","limit"));
                return assignments.courierList(access(context),optional(http.getParameter("after")),limit(http.getParameter("limit")));
            });
        });
    }
    @GetMapping("/api/v1/courier/delivery-assignments/{assignmentId}")
    public ResponseEntity<DeliveryAssignmentLoadReads.Load> courierDetail(@PathVariable String assignmentId,HttpServletRequest http){
        return safe(()->{
            var request=courierRequests.current();return courier.execute(request.encodedAccess(),request.requestId(),context->{
                closed(http,Set.of());return loads.courier(access(context),uuid(assignmentId));
            });
        });
    }
    private static <T>ResponseEntity<T> safe(Supplier<T> work){
        try{return ResponseEntity.ok().header("Cache-Control","no-store").body(work.get());}
        catch(IdentityCommandFailure failure){throw problem(401,"SESSION_INVALID");}
        catch(DeliveryAssignments.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;
            case AUTHORITY_REQUIRED->403;
            case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE->412;
            case STATE_CONFLICT,IDEMPOTENCY_CONFLICT->409;
            case ASSIGNMENT_UNAVAILABLE->503;
        },failure.code().name());}
        catch(org.springframework.dao.DataAccessException|IllegalStateException failure){throw problem(503,"ASSIGNMENT_UNAVAILABLE");}
    }
    static void closed(HttpServletRequest http,Set<String> keys){
        closed(http, keys, "ASSIGNMENT_UNAVAILABLE");
    }
    static void closed(HttpServletRequest http, Set<String> keys, String unavailable) {
        try{
            if(!keys.containsAll(http.getParameterMap().keySet())
                ||http.getParameterMap().values().stream().anyMatch(values->values.length!=1)
                ||http.getHeader("Transfer-Encoding")!=null||http.getInputStream().read()!=-1)throw problem(400,"VALIDATION_FAILED");
        }catch(IOException failure){throw problem(503,unavailable);}
    }
    static UUID uuid(String value){
        try{var id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}
        catch(IllegalArgumentException failure){throw problem(400,"VALIDATION_FAILED");}
    }
    static UUID optional(String value){return value==null?null:uuid(value);}
    static int limit(String value){
        if(value==null)return 25;
        if(!value.matches("[1-9][0-9]?"))throw problem(400,"VALIDATION_FAILED");
        int parsed=Integer.parseInt(value);if(parsed>50)throw problem(400,"VALIDATION_FAILED");return parsed;
    }
}
