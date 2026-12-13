package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Approved closed transport/receiving wire, behind separate native Courier and OPS ingress. */
@RestController @Profile("customer & identity")
public final class LinehaulReceivingHttp {
    private final OperationalStaffAdmission ops;private final StaffRequestContext opsRequests;
    private final CourierAdmission couriers;private final StaffRequestContext courierRequests;private final LinehaulReceivingWorkflow flow;
    public LinehaulReceivingHttp(OperationalStaffAdmission ops,@Qualifier("operationsRequests")StaffRequestContext opsRequests,
        CourierAdmission couriers,@Qualifier("courierRequests")StaffRequestContext courierRequests,LinehaulReceivingWorkflow flow){
        this.ops=ops;this.opsRequests=opsRequests;this.couriers=couriers;this.courierRequests=courierRequests;this.flow=flow;
    }
    private static CustomerProfileHttp.HttpProblem failure(LinehaulPlanning.Code code){return problem(switch(code){
        case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
        case PRECONDITION_STALE->412;case STATE_CONFLICT,IDEMPOTENCY_CONFLICT,ROUTE_STALE->409;case TRANSFER_UNAVAILABLE->503;
    },code.name());}
    private <T>T execute(Supplier<T> action){try{return action.get();}
        catch(LinehaulPlanning.Failure error){throw failure(error.code());}
        catch(IdentityCommandFailure error){throw problem(401,"SESSION_INVALID");}
        catch(org.springframework.dao.DataAccessException error){
            for(Throwable cause=error;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
                String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
                for(var code:LinehaulPlanning.Code.values())if(first.equals("ERROR: "+code.name()))throw failure(code);
            }throw problem(503,"TRANSFER_UNAVAILABLE");
        }
        catch(IllegalStateException error){throw problem(503,"TRANSFER_UNAVAILABLE");}
        catch(IllegalArgumentException error){throw problem(400,"VALIDATION_FAILED");}
    }
    private <T>T ops(java.util.function.Function<OperationalStaffAdmission.Context,T> work){var r=opsRequests.current();return execute(()->ops.execute(r.encodedAccess(),r.requestId(),work));}
    private <T>T courier(java.util.function.Function<CourierAdmission.Context,T> work){var r=courierRequests.current();return execute(()->couriers.execute(r.encodedAccess(),r.requestId(),work));}
    private static long expected(HttpServletRequest r){long v=version(r);if(v<1||v>=9007199254740991L)throw problem(400,"VALIDATION_FAILED");return v;}
    private static List<UUID> references(JsonNode node,int max){
        if(node==null||!node.isArray()||node.size()>max)throw problem(400,"VALIDATION_FAILED");
        var values=new ArrayList<UUID>();for(var item:node)values.add(uuid(text(item)));
        if(new HashSet<>(values).size()!=values.size())throw problem(400,"VALIDATION_FAILED");return List.copyOf(values);
    }
    private static void routed(HttpServletRequest r){closed(r,Set.of("view"));if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");}
    @GetMapping(value="/api/v1/courier/trips/{tripId}/transport",params="view=ROUTING_2")
    public ResponseEntity<LinehaulTransport.RoutedWorkspace> transportRouted(@PathVariable String tripId,HttpServletRequest r){
        routed(r);UUID trip=uuid(tripId);var result=courier(c->flow.transportRoutedDetail(c,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping(value="/api/v1/courier/transport-commands/{key}",params="view=ROUTING_2")
    public LinehaulTransport.RoutedResult transportRoutedRecovery(@PathVariable String key,HttpServletRequest r){routed(r);UUID original=uuid(key);return courier(c->flow.transportRoutedRecover(c,original));}
    @PostMapping(value="/api/v1/courier/trips/{tripId}/departures",params="view=ROUTING_2")
    public ResponseEntity<LinehaulTransport.RoutedResult> routedDepart(@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedMilestone(tripId,LinehaulTransport.Operation.DEPART,r);}
    @PostMapping(value="/api/v1/courier/trips/{tripId}/arrivals",params="view=ROUTING_2")
    public ResponseEntity<LinehaulTransport.RoutedResult> routedArrive(@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedMilestone(tripId,LinehaulTransport.Operation.ARRIVE,r);}
    private ResponseEntity<LinehaulTransport.RoutedResult> routedMilestone(String tripId,LinehaulTransport.Operation operation,HttpServletRequest r)throws IOException{
        if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long expected=expected(r);
        var input=body(r,Set.of("routing"),4096,Set.of("view"));var reference=routeReference(input.get("routing"));
        var result=courier(c->flow.transportRoutedCommand(c,key,operation,new LinehaulTransport.RoutedCommand(trip,expected,reference)));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }
    private static LinehaulHandover.RouteReference routeReference(JsonNode ref){
        if(ref==null||!ref.isObject()||!ref.propertyNames().equals(Set.of("routeVersion","routeRevisionId"))||!ref.get("routeVersion").isIntegralNumber()||!ref.get("routeVersion").toString().matches("(0|[1-9][0-9]{0,15})"))throw problem(400,"VALIDATION_FAILED");
        long routeVersion=Long.parseLong(ref.get("routeVersion").toString());if(routeVersion>9007199254740991L)throw problem(400,"VALIDATION_FAILED");
        UUID revision=ref.get("routeRevisionId").isNull()?null:uuid(text(ref.get("routeRevisionId")));if(routeVersion==0?revision!=null:revision==null)throw problem(400,"VALIDATION_FAILED");
        return new LinehaulHandover.RouteReference(routeVersion,revision);
    }
    @GetMapping("/api/v1/courier/trips/{tripId}/transport")
    public ResponseEntity<LinehaulTransport.Workspace> transport(@PathVariable String tripId,HttpServletRequest r){
        closed(r,Set.of());UUID trip=uuid(tripId);var result=courier(c->flow.transportDetail(c,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping("/api/v1/courier/transport-commands/{key}")
    public LinehaulTransport.Result transportRecovery(@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID original=uuid(key);return courier(c->flow.transportRecover(c,original));}
    @PostMapping("/api/v1/courier/trips/{tripId}/departures")
    public ResponseEntity<LinehaulTransport.Result> depart(@PathVariable String tripId,HttpServletRequest r)throws IOException{return milestone(tripId,LinehaulTransport.Operation.DEPART,r);}
    @PostMapping("/api/v1/courier/trips/{tripId}/arrivals")
    public ResponseEntity<LinehaulTransport.Result> arrive(@PathVariable String tripId,HttpServletRequest r)throws IOException{return milestone(tripId,LinehaulTransport.Operation.ARRIVE,r);}
    private ResponseEntity<LinehaulTransport.Result> milestone(String tripId,LinehaulTransport.Operation operation,HttpServletRequest r)throws IOException{
        UUID trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long v=expected(r);body(r,Set.of(),4096);
        var result=courier(c->flow.transportCommand(c,key,operation,new LinehaulTransport.Command(trip,v)));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/incoming-trips")
    public LinehaulReceiving.Page incoming(@PathVariable String siteId,HttpServletRequest r){
        closed(r,Set.of("after","limit"));UUID site=uuid(siteId),after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));
        return ops(c->flow.incoming(c,site,after,size));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving")
    public ResponseEntity<LinehaulReceiving.Workspace> receiving(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r){
        closed(r,Set.of());UUID site=uuid(siteId),trip=uuid(tripId);var result=ops(c->flow.receivingDetail(c,site,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/receiving-commands/{key}")
    public LinehaulReceiving.Result receivingRecovery(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){closed(r,Set.of());UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.receivingRecover(c,site,original));}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/scans")
    public ResponseEntity<LinehaulReceiving.Result> scan(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return receive(siteId,tripId,LinehaulReceiving.Operation.SCAN,r);}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/reconciliations")
    public ResponseEntity<LinehaulReceiving.Result> reconcile(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return receive(siteId,tripId,LinehaulReceiving.Operation.RECONCILE,r);}
    @PostMapping("/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/confirmations")
    public ResponseEntity<LinehaulReceiving.Result> confirm(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return receive(siteId,tripId,LinehaulReceiving.Operation.CONFIRM,r);}
    private ResponseEntity<LinehaulReceiving.Result> receive(String siteId,String tripId,LinehaulReceiving.Operation operation,HttpServletRequest r)throws IOException{
        var input=receivingInput(siteId,tripId,operation,r,false);var result=ops(c->flow.receivingCommand(c,input.site(),input.key(),operation,input.command()));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }
    private record ReceivingInput(UUID site,UUID key,LinehaulReceiving.Command command,LinehaulHandover.RouteReference routing){}
    private ReceivingInput receivingInput(String siteId,String tripId,LinehaulReceiving.Operation operation,HttpServletRequest r,boolean routed)throws IOException{
        if(routed&&!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID site=uuid(siteId),trip=uuid(tripId),key=uuid(single(r,"Idempotency-Key"));long v=expected(r);
        Set<String> fields=switch(operation){case SCAN->Set.of("kind","value");case RECONCILE->Set.of("scanIds","damagedParcelIds");case CONFIRM->Set.of("scanIds");};
        if(routed){fields=new HashSet<>(fields);fields.add("routing");}
        var json=body(r,fields,32768,routed?Set.of("view"):Set.of());LinehaulReceiving.Scan scan=null;List<UUID> scans=null,damaged=null;
        if(operation==LinehaulReceiving.Operation.SCAN){
            LinehaulReceiving.ScanKind kind;try{kind=LinehaulReceiving.ScanKind.valueOf(text(json.get("kind")));}catch(IllegalArgumentException bad){throw problem(400,"VALIDATION_FAILED");}
            String value=text(json.get("value"));if(value.isBlank()||!value.equals(value.trim())||value.length()>160)throw problem(400,"VALIDATION_FAILED");
            if(kind==LinehaulReceiving.ScanKind.SEAL)uuid(value);scan=new LinehaulReceiving.Scan(kind,value);
        }else{
            scans=references(json.get("scanIds"),201);if(operation==LinehaulReceiving.Operation.CONFIRM&&scans.isEmpty())throw problem(400,"VALIDATION_FAILED");
            if(operation==LinehaulReceiving.Operation.RECONCILE)damaged=references(json.get("damagedParcelIds"),200);
        }
        return new ReceivingInput(site,key,new LinehaulReceiving.Command(trip,v,scan,scans,damaged),routed?routeReference(json.get("routing")):null);
    }

    @GetMapping(value="/api/v1/ops/sites/{siteId}/incoming-trips",params="view=ROUTING_2")
    public LinehaulReceiving.RoutedPage incomingRouted(@PathVariable String siteId,HttpServletRequest r){
        closed(r,Set.of("view","after","limit"));if(!"ROUTING_2".equals(r.getParameter("view")))throw problem(400,"VALIDATION_FAILED");
        UUID site=uuid(siteId),after=r.getParameter("after")==null?null:uuid(r.getParameter("after"));int size=limit(r.getParameter("limit"));return ops(c->flow.incomingRouted(c,site,after,size));
    }
    @GetMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving",params="view=ROUTING_2")
    public ResponseEntity<LinehaulReceiving.RoutedWorkspace> receivingRouted(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r){
        routed(r);UUID site=uuid(siteId),trip=uuid(tripId);var result=ops(c->flow.receivingRoutedDetail(c,site,trip));return ResponseEntity.ok().eTag("i"+result.trip().version()).body(result);
    }
    @GetMapping(value="/api/v1/ops/sites/{siteId}/receiving-commands/{key}",params="view=ROUTING_2")
    public LinehaulReceiving.RoutedResult receivingRoutedRecovery(@PathVariable String siteId,@PathVariable String key,HttpServletRequest r){routed(r);UUID site=uuid(siteId),original=uuid(key);return ops(c->flow.receivingRoutedRecover(c,site,original));}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/scans",params="view=ROUTING_2")
    public ResponseEntity<LinehaulReceiving.RoutedResult> routedScan(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedReceive(siteId,tripId,LinehaulReceiving.Operation.SCAN,r);}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/reconciliations",params="view=ROUTING_2")
    public ResponseEntity<LinehaulReceiving.RoutedResult> routedReconcile(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedReceive(siteId,tripId,LinehaulReceiving.Operation.RECONCILE,r);}
    @PostMapping(value="/api/v1/ops/sites/{siteId}/transfers/{tripId}/receiving/confirmations",params="view=ROUTING_2")
    public ResponseEntity<LinehaulReceiving.RoutedResult> routedConfirm(@PathVariable String siteId,@PathVariable String tripId,HttpServletRequest r)throws IOException{return routedReceive(siteId,tripId,LinehaulReceiving.Operation.CONFIRM,r);}
    private ResponseEntity<LinehaulReceiving.RoutedResult> routedReceive(String siteId,String tripId,LinehaulReceiving.Operation operation,HttpServletRequest r)throws IOException{
        var input=receivingInput(siteId,tripId,operation,r,true);var base=input.command();
        var command=new LinehaulReceiving.RoutedCommand(base.tripId(),base.expectedVersion(),base.scan(),base.scanIds(),base.damagedParcelIds(),input.routing());
        var result=ops(c->flow.receivingRoutedCommand(c,input.site(),input.key(),operation,command));return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.workspace().trip().version()).body(result);
    }
}
