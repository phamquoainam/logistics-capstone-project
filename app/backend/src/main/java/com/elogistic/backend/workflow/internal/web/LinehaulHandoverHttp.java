package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulHandoverWorkflow;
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

/** Exact accepted handover wire, behind separate existing OPS/browser and Courier/native ingress. */
@RestController @Profile("customer & identity")
public final class LinehaulHandoverHttp {
    private final OperationalStaffAdmission ops;private final StaffRequestContext opsRequests;
    private final CourierAdmission courier;private final StaffRequestContext courierRequests;private final LinehaulHandoverWorkflow flow;
    public LinehaulHandoverHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission courier,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulHandoverWorkflow flow){
        this.ops=ops;this.opsRequests=opsRequests;this.courier=courier;this.courierRequests=courierRequests;this.flow=flow;
    }
    private static CustomerProfileHttp.HttpProblem failure(LinehaulPlanning.Code code){return problem(switch(code){
        case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
        case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT,ROUTE_STALE->409;case TRANSFER_UNAVAILABLE->503;
    },code.name());}
    private <T>T execute(Supplier<T> action){try{return action.get();}
        catch(LinehaulPlanning.Failure e){throw failure(e.code());}
        catch(IdentityCommandFailure e){throw problem(401,"SESSION_INVALID");}
        catch(StationInventory.Failure e){throw failure(switch(e.code()){case VALIDATION_FAILED->LinehaulPlanning.Code.VALIDATION_FAILED;case AUTHORITY_REQUIRED->LinehaulPlanning.Code.AUTHORITY_REQUIRED;case RESOURCE_NOT_FOUND->LinehaulPlanning.Code.RESOURCE_NOT_FOUND;case INVENTORY_UNAVAILABLE->LinehaulPlanning.Code.TRANSFER_UNAVAILABLE;});}
        catch(StationSorting.Failure e){throw failure(switch(e.code()){case VALIDATION_FAILED->LinehaulPlanning.Code.VALIDATION_FAILED;case SESSION_INVALID->LinehaulPlanning.Code.SESSION_INVALID;case AUTHORITY_REQUIRED->LinehaulPlanning.Code.AUTHORITY_REQUIRED;case RESOURCE_NOT_FOUND->LinehaulPlanning.Code.RESOURCE_NOT_FOUND;case PRECONDITION_STALE->LinehaulPlanning.Code.PRECONDITION_STALE;case ROUTE_STALE->LinehaulPlanning.Code.ROUTE_STALE;case STATE_CONFLICT->LinehaulPlanning.Code.STATE_CONFLICT;case IDEMPOTENCY_CONFLICT->LinehaulPlanning.Code.IDEMPOTENCY_CONFLICT;case ROUTE_UNAVAILABLE,SORTING_UNAVAILABLE->LinehaulPlanning.Code.TRANSFER_UNAVAILABLE;});}

        catch(com.elogistic.backend.merchant.api.CoverageAdministration.Failure e){throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(org.springframework.dao.DataAccessException e){for(Throwable cause=e;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
            String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");for(var code:LinehaulPlanning.Code.values())if(first.equals("ERROR: "+code.name()))throw failure(code);
        }throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalStateException e){throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalArgumentException e){throw problem(400,"VALIDATION_FAILED");}
    }
    private <T>T ops(java.util.function.Function<OperationalStaffAdmission.Context,T> work){var r=opsRequests.current();return execute(()->ops.execute(r.encodedAccess(),r.requestId(),work));}
    private <T>T courier(java.util.function.Function<CourierAdmission.Context,T> work){var r=courierRequests.current();return execute(()->courier.execute(r.encodedAccess(),r.requestId(),work));}
    private static UUID after(HttpServletRequest r){String value=r.getParameter("after");return value==null?null:uuid(value);}
    @GetMapping("/api/v1/ops/sites/{siteId}/handovers")
    public LinehaulHandover.Page list(@PathVariable String siteId,HttpServletRequest r){closed(r,Set.of("after","limit","view"));lifecycle(r);UUID site=uuid(siteId),after=after(r);int limit=limit(r.getParameter("limit"));return ops(c->flow.list(c,site,after,limit));}
    private static boolean lifecycle(HttpServletRequest r){String view=r.getParameter("view");if(view!=null&&!"LIFECYCLE_2".equals(view))throw problem(400,"VALIDATION_FAILED");return view!=null;}
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover")
    public ResponseEntity<LinehaulHandover.Workspace> detail(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r){closed(r,Set.of("view"));boolean current=lifecycle(r);UUID site=uuid(siteId),trip=uuid(tripId);return workspace(ops(c->current?flow.detailLifecycle(c,site,trip):flow.detail(c,site,trip)));}
    @GetMapping("/api/v1/ops/sites/{siteId}/handover-commands/{key}")
    public LinehaulHandover.Result recover(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.recover(c,site,original));}
    @GetMapping("/api/v1/courier/handovers")
    public LinehaulPlanning.CourierPage assigned(HttpServletRequest r){closed(r,Set.of("after","limit"));UUID after=after(r);int limit=limit(r.getParameter("limit"));return courier(c->flow.courierList(c,after,limit));}
    @GetMapping("/api/v1/courier/trips/{tripId}/handover")
    public ResponseEntity<LinehaulHandover.Workspace> assignedDetail(@PathVariable String tripId,HttpServletRequest r){closed(r,Set.of());UUID trip=uuid(tripId);return workspace(courier(c->flow.courierDetail(c,trip)));}
    @GetMapping("/api/v1/courier/linehaul-commands/{key}")
    public LinehaulHandover.Result courierRecover(@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID original=uuid(key);return courier(c->flow.courierRecover(c,original));}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/scans")
    public ResponseEntity<LinehaulHandover.Result> opsScan(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return write(siteId,tripId,true,r);}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/confirmations")
    public ResponseEntity<LinehaulHandover.Result> opsConfirm(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return write(siteId,tripId,false,r);}
    @PostMapping("/api/v1/courier/trips/{tripId}/handover/scans")
    public ResponseEntity<LinehaulHandover.Result> courierScan(@PathVariable String tripId,HttpServletRequest r)throws IOException{return write(null,tripId,true,r);}
    @PostMapping("/api/v1/courier/trips/{tripId}/handover/confirmations")
    public ResponseEntity<LinehaulHandover.Result> courierConfirm(@PathVariable String tripId,HttpServletRequest r)throws IOException{return write(null,tripId,false,r);}
    private ResponseEntity<LinehaulHandover.Result> write(String siteId,String tripId,boolean scan,HttpServletRequest r)throws IOException{
        UUID site=siteId==null?null:uuid(siteId),trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long expected=version(r);
        if(expected<1||expected>=9007199254740991L)throw problem(400,"VALIDATION_FAILED");
        var input=body(r,scan?Set.of("kind","value"):site==null?Set.of("vehicleChecked","loadChecked"):Set.of(),4096);
        LinehaulHandover.Scan scanned=null;LinehaulHandover.Checklist checklist=null;
        if(scan){
            LinehaulHandover.ScanKind kind;try{kind=LinehaulHandover.ScanKind.valueOf(text(input.get("kind")));}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
            String value=text(input.get("value"));if(kind==LinehaulHandover.ScanKind.SEAL)uuid(value);else if(!value.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
            scanned=new LinehaulHandover.Scan(kind,value);
        }else if(site==null){
            for(String field:List.of("vehicleChecked","loadChecked"))if(!input.get(field).isBoolean()||!input.get(field).asBoolean())throw problem(400,"VALIDATION_FAILED");
            checklist=new LinehaulHandover.Checklist(true,true);
        }
        var operation=scan?LinehaulHandover.Operation.SCAN:LinehaulHandover.Operation.CONFIRM;
        var command=new LinehaulHandover.Command(trip,expected,scanned,checklist);
        var result=site==null?courier(c->flow.courierCommand(c,key,operation,command)):ops(c->flow.command(c,site,key,operation,command));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }
    private static void routed(HttpServletRequest r,Set<String> extra){var allowed=new HashSet<>(extra);allowed.add("view");closed(r,allowed);if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");}
    @GetMapping(value="/api/v1/ops/sites/{siteId}/handovers",params="view=ROUTING_2")
    public LinehaulHandover.RoutedPage routedList(@PathVariable String siteId,HttpServletRequest r){routed(r,Set.of("after","limit"));UUID site=uuid(siteId),after=after(r);int limit=limit(r.getParameter("limit"));return ops(c->flow.routedList(c,site,after,limit));}
    @GetMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedWorkspace> routedDetail(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r){routed(r,Set.of());UUID site=uuid(siteId),trip=uuid(tripId);var result=ops(c->flow.routedDetail(c,site,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);}
    @GetMapping(value="/api/v1/ops/sites/{siteId}/handover-commands/{key}",params="view=ROUTING_2")
    public LinehaulHandover.RoutedResult routedRecover(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){routed(r,Set.of());UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.routedRecover(c,site,original));}
    @GetMapping(value="/api/v1/courier/handovers",params="view=ROUTING_2")
    public LinehaulHandover.RoutedPage courierRoutedList(HttpServletRequest r){routed(r,Set.of("after","limit"));UUID after=after(r);int limit=limit(r.getParameter("limit"));return courier(c->flow.courierRoutedList(c,after,limit));}
    @GetMapping(value="/api/v1/courier/trips/{tripId}/handover",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedWorkspace> courierRoutedDetail(@PathVariable String tripId,HttpServletRequest r){routed(r,Set.of());UUID trip=uuid(tripId);var result=courier(c->flow.courierRoutedDetail(c,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);}
    @GetMapping(value="/api/v1/courier/linehaul-commands/{key}",params="view=ROUTING_2")
    public LinehaulHandover.RoutedResult courierRoutedRecover(@PathVariable String key,HttpServletRequest r){routed(r,Set.of());UUID original=uuid(key);return courier(c->flow.courierRoutedRecover(c,original));}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/scans",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedResult> opsRoutedScan(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedWrite(siteId,tripId,true,r);}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/handover/confirmations",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedResult> opsRoutedConfirm(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedWrite(siteId,tripId,false,r);}
    @PostMapping(value="/api/v1/courier/trips/{tripId}/handover/scans",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedResult> courierRoutedScan(@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedWrite(null,tripId,true,r);}
    @PostMapping(value="/api/v1/courier/trips/{tripId}/handover/confirmations",params="view=ROUTING_2")
    public ResponseEntity<LinehaulHandover.RoutedResult> courierRoutedConfirm(@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedWrite(null,tripId,false,r);}
    private ResponseEntity<LinehaulHandover.RoutedResult> routedWrite(String siteId,String tripId,boolean scan,HttpServletRequest r)throws IOException{
        if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID site=siteId==null?null:uuid(siteId),trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long expected=version(r);
        if(expected<1||expected>=9007199254740991L)throw problem(400,"VALIDATION_FAILED");
        var fields=new HashSet<>(scan?Set.of("kind","value"):site==null?Set.of("vehicleChecked","loadChecked"):Set.<String>of());fields.add("routing");
        var input=body(r,fields,4096,Set.of("view"));var ref=input.get("routing");
        if(ref==null||!ref.isObject()||!ref.propertyNames().equals(Set.of("routeVersion","routeRevisionId"))
            ||!ref.get("routeVersion").isIntegralNumber()||!ref.get("routeVersion").toString().matches("(0|[1-9][0-9]{0,15})"))throw problem(400,"VALIDATION_FAILED");
        long routeVersion=Long.parseLong(ref.get("routeVersion").toString());
        if(routeVersion<0||routeVersion>9007199254740991L)throw problem(400,"VALIDATION_FAILED");
        UUID revision=ref.get("routeRevisionId").isNull()?null:uuid(text(ref.get("routeRevisionId")));
        if(routeVersion==0?revision!=null:revision==null)throw problem(400,"VALIDATION_FAILED");
        LinehaulHandover.Scan scanned=null;LinehaulHandover.Checklist checklist=null;
        if(scan){LinehaulHandover.ScanKind kind;try{kind=LinehaulHandover.ScanKind.valueOf(text(input.get("kind")));}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
            String value=text(input.get("value"));if(kind==LinehaulHandover.ScanKind.SEAL)uuid(value);else if(!value.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");scanned=new LinehaulHandover.Scan(kind,value);
        }else if(site==null){for(String field:List.of("vehicleChecked","loadChecked"))if(!input.get(field).isBoolean()||!input.get(field).asBoolean())throw problem(400,"VALIDATION_FAILED");checklist=new LinehaulHandover.Checklist(true,true);}
        var operation=scan?LinehaulHandover.Operation.SCAN:LinehaulHandover.Operation.CONFIRM;var command=new LinehaulHandover.RoutedCommand(trip,expected,scanned,checklist,new LinehaulHandover.RouteReference(routeVersion,revision));
        var result=site==null?courier(c->flow.courierRoutedCommand(c,key,operation,command)):ops(c->flow.routedCommand(c,site,key,operation,command));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }

    private static ResponseEntity<LinehaulHandover.Workspace> workspace(LinehaulHandover.Workspace result){return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);}
}
