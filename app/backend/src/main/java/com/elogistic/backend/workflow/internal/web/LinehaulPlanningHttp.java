package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulPlanningWorkflow;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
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

/** Existing native OPS and COURIER ingress; no client actor, custody, route or coverage authority. */
@RestController @Profile("customer & identity")
public final class LinehaulPlanningHttp {
    private final OperationalStaffAdmission ops;private final StaffRequestContext opsRequests;
    private final CourierAdmission courier;private final StaffRequestContext courierRequests;private final LinehaulPlanningWorkflow flow;private final LinehaulReceivingWorkflow transport;
    public LinehaulPlanningHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission courier,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulPlanningWorkflow flow){
        this(ops,opsRequests,courier,courierRequests,flow,null);
    }
    @org.springframework.beans.factory.annotation.Autowired
    public LinehaulPlanningHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission courier,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulPlanningWorkflow flow,LinehaulReceivingWorkflow transport){
        this.ops=ops;this.opsRequests=opsRequests;this.courier=courier;this.courierRequests=courierRequests;this.flow=flow;this.transport=transport;
    }
    private static CustomerProfileHttp.HttpProblem failure(LinehaulPlanning.Code code){return problem(switch(code){
        case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
        case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT,ROUTE_STALE->409;case TRANSFER_UNAVAILABLE->503;
    },code.name());}
    private <T>T execute(Supplier<T> action){try{return action.get();}
        catch(LinehaulPlanning.Failure e){throw failure(e.code());}
        catch(IdentityCommandFailure e){throw problem(401,"SESSION_INVALID");}
        catch(StationInventory.Failure e){throw problem(switch(e.code()){case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case INVENTORY_UNAVAILABLE->503;},e.code().name());}
        catch(org.springframework.dao.DataAccessException e){for(Throwable cause=e;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
            String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");for(var code:LinehaulPlanning.Code.values())if(first.equals("ERROR: "+code.name()))throw failure(code);
        }throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalStateException e){throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalArgumentException e){throw problem(400,"VALIDATION_FAILED");}
    }
    private <T>T ops(java.util.function.Function<OperationalStaffAdmission.Context,T> work){var r=opsRequests.current();return execute(()->ops.execute(r.encodedAccess(),r.requestId(),work));}
    private <T>T courier(java.util.function.Function<CourierAdmission.Context,T> work){var r=courierRequests.current();return execute(()->courier.execute(r.encodedAccess(),r.requestId(),work));}
    private static UUID optional(HttpServletRequest r,String name){String value=r.getParameter(name);return value==null?null:uuid(value);}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers")
    public LinehaulPlanning.Page list(@PathVariable String siteId,HttpServletRequest r){closed(r,Set.of("code","driverId","after","limit","view"));String view=r.getParameter("view");if(view!=null&&!"LIFECYCLE_2".equals(view))throw problem(400,"VALIDATION_FAILED");UUID site=uuid(siteId),driver=optional(r,"driverId"),after=optional(r,"after");int limit=limit(r.getParameter("limit"));String code=r.getParameter("code");
        if(code!=null&&(code.isBlank()||!code.equals(code.trim())||code.length()>80))throw problem(400,"VALIDATION_FAILED");return ops(c->flow.list(c,site,code,driver,after,limit));}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers/eligible-manifests")
    public LinehaulPlanning.EligiblePage eligible(@PathVariable String siteId,HttpServletRequest r){closed(r,Set.of("after","limit"));UUID site=uuid(siteId),after=optional(r,"after");int limit=limit(r.getParameter("limit"));return ops(c->flow.eligible(c,site,after,limit));}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers/drivers")
    public LinehaulPlanning.Drivers drivers(@PathVariable String siteId,HttpServletRequest r){closed(r,Set.of("manifestId","after","limit"));UUID site=uuid(siteId),manifest=uuid(r.getParameter("manifestId")),after=optional(r,"after");int limit=limit(r.getParameter("limit"));return ops(c->flow.drivers(c,site,manifest,after,limit));}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}")
    public ResponseEntity<LinehaulPlanning.Trip> detail(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),trip=uuid(tripId);var result=ops(c->flow.detail(c,site,trip));return ResponseEntity.ok().eTag("i"+result.version()).body(result);}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfer-commands/{key}")
    public LinehaulPlanning.Result recover(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.recover(c,site,original));}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers")
    public ResponseEntity<LinehaulPlanning.Result> create(@PathVariable String siteId,HttpServletRequest r)throws IOException{return write(siteId,null,r);}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/assignment")
    public ResponseEntity<LinehaulPlanning.Result> reassign(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return write(siteId,tripId,r);}
    private ResponseEntity<LinehaulPlanning.Result> write(String siteId,String tripId,HttpServletRequest r)throws IOException{
        UUID site=uuid(siteId),trip=tripId==null?null:uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long expected=version(r);
        if(expected>9007199254740990L||trip==null&&expected!=0||trip!=null&&expected<1)throw problem(400,"VALIDATION_FAILED");
        var input=body(r,trip==null?Set.of("manifestId","manifestVersion","sealId","driverId"):Set.of("driverId"),65536);
        long manifestVersion=trip==null?number(input.get("manifestVersion")):0;if(manifestVersion>9007199254740991L)throw problem(400,"VALIDATION_FAILED");
        var command=new LinehaulPlanning.Command(trip,expected,trip==null?uuid(text(input.get("manifestId"))):null,manifestVersion,
            trip==null?uuid(text(input.get("sealId"))):null,uuid(text(input.get("driverId"))));
        var result=ops(c->flow.command(c,site,key,trip==null?"CREATE":"REASSIGN",command));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping(value="/api/v1/courier/trips",params="view=ROUTING_2")
    public LinehaulPlanning.RoutedPage assignedRouting(HttpServletRequest r){
        closed(r,Set.of("after","limit","view"));
        if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID after=optional(r,"after");int limit=limit(r.getParameter("limit"));
        return courier(c->flow.courierRoutedList(c,after,limit));
    }
    @GetMapping(value="/api/v1/courier/trips/{tripId}",params="view=ROUTING_2")
    public ResponseEntity<LinehaulPlanning.RoutedTrip> assignedRoutingDetail(@PathVariable String tripId,HttpServletRequest r){
        closed(r,Set.of("view"));if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID trip=uuid(tripId);var result=courier(c->flow.courierRoutedDetail(c,trip));
        return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping(value="/api/v1/courier/trips",params="view=TRANSPORT_ROUTING_2")
    public LinehaulPlanning.RoutedPage routedTransportList(HttpServletRequest r){
        closed(r,Set.of("view","after","limit"));if(!"TRANSPORT_ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");UUID after=optional(r,"after");int limit=limit(r.getParameter("limit"));
        return courier(c->{if(transport==null)throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);return transport.transportRoutedList(c,after,limit);});
    }
    @GetMapping("/api/v1/courier/trips")
    public LinehaulPlanning.CourierPage assigned(HttpServletRequest r){
        closed(r,Set.of("after","limit","view"));UUID after=optional(r,"after");int limit=limit(r.getParameter("limit"));String view=r.getParameter("view");
        if(view!=null&&!"TRANSPORT_1".equals(view))throw problem(400,"VALIDATION_FAILED");
        return courier(c->{if(view==null)return flow.courierList(c,after,limit);
            if(transport==null)throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);
            return transport.transportList(c,after,limit);});
    }
    @GetMapping("/api/v1/courier/trips/{tripId}")
    public ResponseEntity<LinehaulPlanning.Trip> assignedDetail(@PathVariable String tripId,HttpServletRequest r){closed(r,Set.of());UUID trip=uuid(tripId);var result=courier(c->flow.courierDetail(c,trip));return ResponseEntity.ok().eTag("i"+result.version()).body(result);}
}
