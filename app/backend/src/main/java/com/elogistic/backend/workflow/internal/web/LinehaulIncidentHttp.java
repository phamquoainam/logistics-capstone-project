package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulIncidentWorkflow;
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

/** Driver declarations and scoped Ops reads, never a transport milestone or custody command. */
@RestController @Profile("customer & identity")
public final class LinehaulIncidentHttp {
    private static final long MAX=9007199254740991L;
    private final OperationalStaffAdmission ops;private final StaffRequestContext opsRequests;
    private final CourierAdmission couriers;private final StaffRequestContext courierRequests;private final LinehaulIncidentWorkflow flow;
    public LinehaulIncidentHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission couriers,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulIncidentWorkflow flow){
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
    @GetMapping("/api/v1/courier/incident-trip-contexts")
    public LinehaulIncidentReports.ContextPage courierContexts(HttpServletRequest r){
        closed(r,Set.of("view","after","limit"));
        if(!"INCIDENT_CONTEXT_1".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));
        return courier(c->flow.courierContexts(c,after,size));
    }
    @GetMapping("/api/v1/courier/trips/{tripId}/incidents")
    public LinehaulIncidentReports.History courierHistory(@PathVariable String tripId,HttpServletRequest r){
        closed(r,Set.of("afterSequence","limit"));UUID trip=uuid(tripId);Long after=afterSequence(r.getParameter("afterSequence"));int size=limit(r.getParameter("limit"));
        return courier(c->flow.courierHistory(c,trip,after,size));
    }
    @PostMapping("/api/v1/courier/trips/{tripId}/incidents")
    public ResponseEntity<LinehaulIncidentReports.Result> report(@PathVariable String tripId,HttpServletRequest r)throws IOException{
        UUID trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long expected=expected(r);
        var json=body(r,Set.of("assignmentId","assignmentVersion","type","reason"),16384);
        UUID assignment=uuid(text(json.get("assignmentId")));var node=json.get("assignmentVersion");
        if(node==null||!node.isIntegralNumber()||!node.canConvertToLong()||node.longValue()<1||node.longValue()>MAX)throw problem(400,"VALIDATION_FAILED");
        LinehaulIncidentReports.Type type;try{type=LinehaulIncidentReports.Type.valueOf(text(json.get("type")));}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
        var command=new LinehaulIncidentReports.Command(trip,expected,assignment,node.longValue(),type,text(json.get("reason")));
        var result=courier(c->flow.report(c,key,command));return ResponseEntity.status(result.receipt().replayed()?200:201).body(result);
    }
    @GetMapping("/api/v1/courier/incident-commands/{key}")
    public LinehaulIncidentReports.Result recover(@PathVariable String key,HttpServletRequest r){
        closed(r,Set.of());UUID original=uuid(key);return courier(c->flow.recover(c,original));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/linehaul-incidents")
    public LinehaulIncidentReports.Inbox opsHistory(@PathVariable String siteId,HttpServletRequest r){
        closed(r,Set.of("tripId","after","limit"));UUID site=uuid(siteId),trip=r.getParameter("tripId")==null?null:uuid(r.getParameter("tripId")),after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));
        return ops(c->flow.opsHistory(c,site,trip,after,size));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/linehaul-incidents/{reportId}")
    public LinehaulIncidentReports.Report opsDetail(@PathVariable String siteId,@PathVariable String reportId,HttpServletRequest r){
        closed(r,Set.of());UUID site=uuid(siteId),report=uuid(reportId);return ops(c->flow.opsDetail(c,site,report));
    }
}
