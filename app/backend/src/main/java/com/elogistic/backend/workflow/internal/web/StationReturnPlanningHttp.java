package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.workflow.internal.StationReturnPlanningWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Only reverse preparation. Source proof, exact cargo and planner duty are resolved on the server. */
@RestController
@Profile("customer & identity & postgres & test & !prod & !production & !demo & !migration")
@ConditionalOnProperty(name="shipping.pilot.return-handover-enabled",havingValue="true")
public final class StationReturnPlanningHttp {
    private final StationReturnPlanningWorkflow workflow;
    private final StaffRequestContext operations;
    private final Environment environment;
    private final String origin;
    public StationReturnPlanningHttp(StationReturnPlanningWorkflow workflow,
            @Qualifier("operationsRequests")StaffRequestContext operations,Environment environment) {
        this.workflow=workflow;this.operations=operations;this.environment=environment;
        origin=environment.getRequiredProperty("identity.security.origin");
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/planning/current")
    public ResponseEntity<?> current(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        guard(request);var body=body(request,Set.of("returnVersion","shipmentId","manifestId","afterManifest"),1024);
        if(request.getHeader("Idempotency-Key")!=null)throw problem(400,"VALIDATION_FAILED");
        var selected=selection(returnId,body);var result=workflow.current(operations.current(),uuid(siteId),selected,
                nullableId(body.get("manifestId")),nullableId(body.get("afterManifest")));
        var route=result.facts().getFirst().route();var rows=new ArrayList<Parcel>();
        for(int i=0;i<result.facts().size();i++) {
            var fact=result.facts().get(i);var state=result.sorting().get(i);var decision=state.decision();
            rows.add(new Parcel(fact.parcelId(),fact.handlingVersion(),state.expectedDecisionVersion(),
                    decision==null?null:decision.id(),decision==null?null:decision.version(),state.allocated(),state.canWrite()));
        }
        var chosen=result.manifest();var manifest=chosen==null?null:manifest(chosen);
        var trip=result.trip();
        // Domain receipts and Seal snapshots contain original keys/actors; never serialize them here.
        return ok(new Workspace(selected.action().id(),2,selected.shipment(),result.stationCode(),
                new Route(reference(route),route.destinationCode(),route.serviceCode()),rows,
                result.manifests().items().stream().map(m->new ManifestRow(m.id(),m.code(),m.version(),m.state(),m.itemCount())).toList(),
                result.manifests().nextAfter(),result.manifests().canWrite(),manifest,
                trip==null?null:new Trip(trip.id(),trip.code(),trip.version(),trip.state()),
                result.drivers()==null?List.of():result.drivers().items().stream().map(d->new Driver(d.accountId(),d.displayName())).toList()));
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/planning/command")
    public ResponseEntity<?> command(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(siteId,returnId,request,false);
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/returns/{returnId}/planning/receipt")
    public ResponseEntity<?> receipt(@PathVariable String siteId,@PathVariable String returnId,HttpServletRequest request)throws IOException {
        return execute(siteId,returnId,request,true);
    }
    private ResponseEntity<?> execute(String rawSite,String rawReturn,HttpServletRequest request,boolean lookup)throws IOException {
        guard(request);UUID site=uuid(rawSite),key=uuid(single(request,"Idempotency-Key"));long expected=version(request);
        if(expected>9007199254740990L)throw problem(400,"VALIDATION_FAILED");
        var body=body(request,Set.of("returnVersion","shipmentId","operation","input","acknowledged"),65536);
        if(!body.get("acknowledged").isBoolean()||!body.get("acknowledged").asBoolean())throw problem(400,"VALIDATION_FAILED");
        var selected=selection(rawReturn,body);String operation=text(body.get("operation"));var input=body.get("input");
        UUID target;long targetVersion;String state;var actor=operations.current();
        switch(operation) {
            case "SORT" -> {
                fields(input,Set.of("parcelId","handlingVersion","route"));
                var command=new StationSorting.Command(uuid(text(input.get("parcelId"))),safeNumber(input.get("handlingVersion")),route(input.get("route")),expected,"Approved Return to original DropOff");
                var result=lookup?workflow.sortReceipt(actor,site,selected,key,command):workflow.sort(actor,site,selected,key,command);
                target=result.decision().id();targetVersion=result.decision().version();state="SORTED";
            }
            case "MANIFEST_CREATE","MANIFEST_SEAL" -> {
                fields(input,Set.of("manifestId","route","items"));var id=nullableId(input.get("manifestId"));
                boolean create=operation.equals("MANIFEST_CREATE");
                if(create?(id!=null||expected!=0):(id==null||expected<1))throw problem(400,"VALIDATION_FAILED");
                var items=input.get("items");if(!items.isArray()||items.isEmpty()||items.size()>200)throw problem(400,"VALIDATION_FAILED");
                var rows=new ArrayList<StationManifest.Selection>();var ids=new HashSet<UUID>();
                for(var item:items) {
                    fields(item,Set.of("parcelId","decisionId","decisionVersion","handlingVersion"));var parcel=uuid(text(item.get("parcelId")));
                    if(!ids.add(parcel))throw problem(400,"VALIDATION_FAILED");
                    rows.add(new StationManifest.Selection(parcel,uuid(text(item.get("decisionId"))),safeNumber(item.get("decisionVersion")),safeNumber(item.get("handlingVersion"))));
                }
                rows.sort(Comparator.comparing(i->i.parcelId().toString()));
                var command=new StationManifest.Command(id,expected,route(input.get("route")),rows);String action=create?"CREATE":"SEAL";
                var result=lookup?workflow.manifestReceipt(actor,site,selected,key,action,command):workflow.manifest(actor,site,selected,key,action,command);
                target=result.manifest().id();targetVersion=result.manifest().version();state=result.manifest().state();
            }
            case "TRIP_CREATE" -> {
                fields(input,Set.of("manifestId","manifestVersion","sealId","driverId"));if(expected!=0)throw problem(400,"VALIDATION_FAILED");
                var command=new LinehaulPlanning.Command(null,0,uuid(text(input.get("manifestId"))),safeNumber(input.get("manifestVersion")),
                        uuid(text(input.get("sealId"))),uuid(text(input.get("driverId"))));
                var result=lookup?workflow.tripReceipt(actor,site,selected,key,command):workflow.trip(actor,site,selected,key,command);
                target=result.trip().id();targetVersion=result.trip().version();state=result.trip().state();
            }
            default -> throw problem(400,"VALIDATION_FAILED");
        }
        return ok(new Receipt(selected.action().id(),2,selected.shipment(),operation,target,targetVersion,state));
    }
    private void guard(HttpServletRequest request) {
        if(!"TEST".equals(environment.getProperty("shipping.pilot.environment"))||!"SANDBOX".equals(environment.getProperty("customer.rollout"))
                ||!environment.getProperty("shipping.pilot.return-handover-enabled",Boolean.class,false))throw problem(503,"RETURN_PLANNING_UNAVAILABLE");
        if(!request.isSecure()||!Collections.list(request.getHeaders("Origin")).equals(List.of(origin)))throw problem(403,"ORIGIN_REJECTED");
        if(request.getQueryString()!=null)throw problem(400,"VALIDATION_FAILED");
    }
    private static StationReturnPlanningWorkflow.Selection selection(String id,JsonNode body) {
        if(safeNumber(body.get("returnVersion"))!=2)throw problem(400,"VALIDATION_FAILED");
        return new StationReturnPlanningWorkflow.Selection(new Revision(uuid(id),2),uuid(text(body.get("shipmentId"))));
    }
    private static long safeNumber(JsonNode value){long n=number(value);if(n>9007199254740991L)throw problem(400,"VALIDATION_FAILED");return n;}
    private static UUID nullableId(JsonNode value){return value.isNull()?null:uuid(text(value));}
    private static StationSorting.RouteReference route(JsonNode value) {
        fields(value,Set.of("destinationSiteId","linkId","linkVersion","originSiteVersion","destinationSiteVersion"));
        return new StationSorting.RouteReference(uuid(text(value.get("destinationSiteId"))),uuid(text(value.get("linkId"))),safeNumber(value.get("linkVersion")),
                safeNumber(value.get("originSiteVersion")),safeNumber(value.get("destinationSiteVersion")));
    }
    private static StationSorting.RouteReference reference(StationNetworkRoutes.Route r) {
        return new StationSorting.RouteReference(r.destinationSiteId(),r.linkId(),r.linkVersion(),r.originSiteVersion(),r.destinationSiteVersion());
    }
    private static Manifest manifest(StationManifest.View view) {
        var m=view.manifest();return new Manifest(m.id(),m.code(),m.version(),m.state(),
                m.items().stream().map(i->new StationManifest.Selection(i.parcelId(),i.decisionId(),i.decisionVersion(),i.handlingVersion())).toList(),
                m.seal()==null?null:m.seal().id(),view.canSeal());
    }
    private record Parcel(UUID parcelId,long handlingVersion,long expectedVersion,UUID decisionId,Long decisionVersion,boolean allocated,boolean canWrite) {}
    private record Route(StationSorting.RouteReference reference,String destinationCode,String serviceCode) {}
    private record ManifestRow(UUID id,String code,long version,String state,int itemCount) {}
    private record Manifest(UUID id,String code,long version,String state,List<StationManifest.Selection> items,UUID sealId,boolean canSeal) {}
    private record Trip(UUID id,String code,long version,String state) {}
    private record Driver(UUID id,String displayName) {}
    private record Workspace(UUID returnId,long returnVersion,UUID shipmentId,String stationCode,Route route,List<Parcel> parcels,
            List<ManifestRow> manifests,UUID nextAfter,boolean canCreateManifest,Manifest manifest,Trip trip,List<Driver> drivers) {}
    private record Receipt(UUID returnId,long returnVersion,UUID shipmentId,String operation,UUID targetId,long targetVersion,String state) {}
    private static ResponseEntity<?> ok(Object body){return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(body);}
    @ExceptionHandler(CustomerProfileHttp.HttpProblem.class)
    ResponseEntity<?> invalid(CustomerProfileHttp.HttpProblem failure){return error(failure.status,failure.code);}
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> failure(RuntimeException failure) {
        if(failure instanceof IdentityCommandFailure)return error(401,"SESSION_INVALID");
        if(failure instanceof SecurityException)return error(404,"RESOURCE_NOT_FOUND");
        if(failure instanceof IllegalArgumentException)return error(400,"VALIDATION_FAILED");
        String code=failure instanceof StationSorting.Failure f?f.code().name():failure instanceof StationManifest.Failure f?f.code().name():
                failure instanceof LinehaulPlanning.Failure f?f.code().name():"RETURN_PLANNING_UNAVAILABLE";
        return error(switch(code){case "VALIDATION_FAILED"->400;case "SESSION_INVALID"->401;case "AUTHORITY_REQUIRED"->403;
            case "RESOURCE_NOT_FOUND"->404;case "PRECONDITION_STALE","ROUTE_STALE"->412;
            case "IDEMPOTENCY_CONFLICT","STATE_CONFLICT"->409;default->503;},code);
    }
    private static ResponseEntity<?> error(int status,String code){return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));}
}
