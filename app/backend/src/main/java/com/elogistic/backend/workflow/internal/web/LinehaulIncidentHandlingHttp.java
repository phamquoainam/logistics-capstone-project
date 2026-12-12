package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulIncidentHandlingWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Explicit closed view selector; no extra Driver body fields or policy installation endpoint. */
@RestController @Profile("customer & identity")
public final class LinehaulIncidentHandlingHttp {
    private static final long MAX=9007199254740991L;
    private final OperationalStaffAdmission ops;private final StaffRequestContext opsRequests;
    private final CourierAdmission couriers;private final StaffRequestContext courierRequests;private final LinehaulIncidentHandlingWorkflow flow;
    public LinehaulIncidentHandlingHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission couriers,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulIncidentHandlingWorkflow flow){
        this.ops=ops;this.opsRequests=opsRequests;this.couriers=couriers;this.courierRequests=courierRequests;this.flow=flow;
    }
    private static CustomerProfileHttp.HttpProblem failure(LinehaulPlanning.Code code){return problem(switch(code){
        case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
        case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT,ROUTE_STALE->409;case TRANSFER_UNAVAILABLE->503;
    },code.name());}
    private <T>T execute(Supplier<T> action){try{return action.get();}
        catch(LinehaulPlanning.Failure error){throw failure(error.code());}
        catch(IdentityCommandFailure error){throw problem(401,"SESSION_INVALID");}
        catch(org.springframework.dao.DataAccessException error){throw failure(JdbcErrors.translate(error));}
        catch(IllegalStateException error){throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalArgumentException error){throw problem(400,"VALIDATION_FAILED");}
    }
    private static final class JdbcErrors {
        static LinehaulPlanning.Code translate(org.springframework.dao.DataAccessException error){
            for(Throwable cause=error;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
                String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
                for(var code:LinehaulPlanning.Code.values())if(first.equals("ERROR: "+code.name()))return code;
            }return LinehaulPlanning.Code.TRANSFER_UNAVAILABLE;
        }
    }
    private <T>T ops(java.util.function.Function<OperationalStaffAdmission.Context,T> work){var r=opsRequests.current();return execute(()->ops.execute(r.encodedAccess(),r.requestId(),work));}
    private <T>T courier(java.util.function.Function<CourierAdmission.Context,T> work){var r=courierRequests.current();return execute(()->couriers.execute(r.encodedAccess(),r.requestId(),work));}
    private static long expected(HttpServletRequest r){long v=version(r);if(v<1||v>MAX)throw problem(400,"VALIDATION_FAILED");return v;}
    private static Long afterSequence(String value){
        if(value==null)return null;if(!value.matches("[1-9][0-9]{0,15}"))throw problem(400,"VALIDATION_FAILED");
        try{long n=Long.parseLong(value);if(n>MAX)throw problem(400,"VALIDATION_FAILED");return n;}catch(NumberFormatException invalid){throw problem(400,"VALIDATION_FAILED");}
    }

    private static void view(HttpServletRequest r){if(!"INCIDENT_HANDLING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");}
    @GetMapping(value="/api/v1/courier/trips/{tripId}/incidents",params="view=INCIDENT_HANDLING_2")
    public LinehaulIncidentHandling.History courierHistory(@PathVariable String tripId,HttpServletRequest r){
        closed(r,Set.of("view","afterSequence","limit"));view(r);UUID trip=uuid(tripId);Long after=afterSequence(r.getParameter("afterSequence"));int size=limit(r.getParameter("limit"));return courier(c->flow.courierHistory(c,trip,after,size));
    }
    @PostMapping(value="/api/v1/courier/trips/{tripId}/incidents",params="view=INCIDENT_HANDLING_2")
    public ResponseEntity<LinehaulIncidentHandling.Result> report(@PathVariable String tripId,HttpServletRequest r)throws IOException{
        view(r);UUID trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long version=expected(r);
        var json=body(r,Set.of("assignmentId","assignmentVersion","type","reason"),16384,Set.of("view"));
        long assignmentVersion=number(json.get("assignmentVersion"));if(assignmentVersion>MAX)throw problem(400,"VALIDATION_FAILED");
        LinehaulIncidentReports.Type type;try{type=LinehaulIncidentReports.Type.valueOf(text(json.get("type")));}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
        var input=new LinehaulIncidentReports.Command(trip,version,uuid(text(json.get("assignmentId"))),assignmentVersion,type,text(json.get("reason")));
        var result=courier(c->flow.report(c,key,input));return ResponseEntity.status(result.receipt().replayed()?200:201).body(result);
    }
    @GetMapping(value="/api/v1/courier/incident-commands/{key}",params="view=INCIDENT_HANDLING_2")
    public LinehaulIncidentHandling.Result recover(@PathVariable String key,HttpServletRequest r){closed(r,Set.of("view"));view(r);UUID original=uuid(key);return courier(c->flow.recover(c,original));}
    @GetMapping("/api/v1/courier/trips/{tripId}/incidents/{reportId}/handling")
    public LinehaulIncidentHandling.OwnStatus ownStatus(@PathVariable String tripId,@PathVariable String reportId,HttpServletRequest r){closed(r,Set.of("view"));view(r);UUID trip=uuid(tripId),report=uuid(reportId);return courier(c->flow.ownStatus(c,trip,report));}
    @GetMapping(value="/api/v1/ops/sites/{siteId}/linehaul-incidents",params="view=INCIDENT_HANDLING_2")
    public LinehaulIncidentHandling.Inbox opsReports(@PathVariable String siteId,HttpServletRequest r){
        closed(r,Set.of("view","tripId","after","limit"));view(r);UUID site=uuid(siteId),trip=r.getParameter("tripId")==null?null:uuid(r.getParameter("tripId")),after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));return ops(c->flow.opsReports(c,site,trip,after,size));
    }
    @GetMapping(value="/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}",params="view=INCIDENT_HANDLING_2")
    public LinehaulIncidentHandling.Report opsReport(@PathVariable String siteId,@PathVariable String reportId,HttpServletRequest r){closed(r,Set.of("view"));view(r);UUID site=uuid(siteId),report=uuid(reportId);return ops(c->flow.opsReport(c,site,report));}
    @GetMapping("/api/v1/ops/sites/{siteId}/linehaul-incident-cases")
    public LinehaulIncidentHandling.CaseInbox inbox(@PathVariable String siteId,HttpServletRequest r){closed(r,Set.of("after","limit"));UUID site=uuid(siteId),after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));return ops(c->flow.inbox(c,site,after,size));}
    @GetMapping("/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling")
    public LinehaulIncidentHandling.Detail detail(@PathVariable String siteId,@PathVariable String reportId,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),report=uuid(reportId);return ops(c->flow.detail(c,site,report));}
    @GetMapping("/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling/history")
    public LinehaulIncidentHandling.CaseHistory history(@PathVariable String siteId,@PathVariable String reportId,HttpServletRequest r){closed(r,Set.of("afterVersion","limit"));UUID site=uuid(siteId),report=uuid(reportId);Long after=afterSequence(r.getParameter("afterVersion"));int size=limit(r.getParameter("limit"));return ops(c->flow.history(c,site,report,after,size));}
    @GetMapping("/api/v1/ops/sites/{siteId}/incident-case-commands/{key}")
    public LinehaulIncidentHandling.CaseResult recoverCommand(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.recoverCommand(c,site,original));}
    @PostMapping("/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}/handling/commands")
    public ResponseEntity<LinehaulIncidentHandling.CaseResult> command(@PathVariable String siteId,@PathVariable String reportId,HttpServletRequest r)throws IOException{
        UUID site=uuid(siteId),report=uuid(reportId),key=uuid(single(r,"Idempotency-Key"));long version=expected(r);if(version==MAX)throw problem(400,"VALIDATION_FAILED");
        var json=body(r,Set.of("action","reason"),16384);LinehaulIncidentHandling.Action action;
        try{action=LinehaulIncidentHandling.Action.valueOf(text(json.get("action")));}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
        var input=new LinehaulIncidentHandling.Command(report,version,action,text(json.get("reason")));var result=ops(c->flow.command(c,site,key,input));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.incidentCase().version()).body(result);
    }
}
