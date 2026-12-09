package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.workflow.internal.StationManifestWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

/** Native Operations Draft and Seal with a closed exact-set command contract. */
@RestController @Profile("customer & identity")
public final class StationManifestHttp {
    private final OperationalStaffAdmission admission;private final StaffRequestContext requests;private final StationManifestWorkflow workflow;
    public StationManifestHttp(OperationalStaffAdmission admission,@Qualifier("operationsRequests")StaffRequestContext requests,StationManifestWorkflow workflow){this.admission=admission;this.requests=requests;this.workflow=workflow;}
    private static CustomerProfileHttp.HttpProblem manifestProblem(StationManifest.Code code){return problem(switch(code){
        case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
        case PRECONDITION_STALE,ROUTE_STALE->412;case IDEMPOTENCY_CONFLICT,STATE_CONFLICT->409;case MANIFEST_UNAVAILABLE->503;
    },code.name());}
    private <T>T execute(Function<OperationalStaffAdmission.Context,T> action){
        var request=requests.current();try{return admission.execute(request.encodedAccess(),request.requestId(),action);}
        catch(StationManifest.Failure failure){throw manifestProblem(failure.code());}
        catch(StationSorting.Failure failure){throw sortingProblem(failure.code());}
        catch(StationInventory.Failure failure){throw problem(switch(failure.code()){case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case INVENTORY_UNAVAILABLE->503;},failure.code().name());}
        catch(StationNetworkRoutes.Failure failure){throw problem(switch(failure.code()){case VALIDATION_FAILED->400;case ROUTE_STALE->412;case ROUTE_UNAVAILABLE->503;},failure.code().name());}
        catch(CoverageAdministration.Failure failure){throw problem(503,"ROUTE_UNAVAILABLE");}
        catch(org.springframework.dao.DataAccessException failure){
            for(Throwable cause=failure;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
                String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");for(var code:StationManifest.Code.values())if(first.equals("ERROR: "+code.name()))throw manifestProblem(code);
            }throw problem(503,"MANIFEST_UNAVAILABLE");
        }
        catch(IllegalStateException failure){throw problem(503,"MANIFEST_UNAVAILABLE");}
        catch(IllegalArgumentException failure){throw problem(400,"VALIDATION_FAILED");}
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/manifests")
    public StationManifest.Page list(@PathVariable String siteId,HttpServletRequest request){
        closed(request,Set.of("code","state","linkId","destinationSiteId","after","limit"));UUID site=uuid(siteId),link=optionalId(request,"linkId"),destination=optionalId(request,"destinationSiteId"),after=optionalId(request,"after");int limit=limit(request.getParameter("limit"));
        String code=request.getParameter("code"),state=request.getParameter("state");if(code!=null&&!code.matches("AP-M-[0-9a-f]{32}")||state!=null&&!Set.of("DRAFT","SEALED").contains(state))throw problem(400,"VALIDATION_FAILED");
        return execute(context->workflow.list(context,site,code,state,link,destination,after,limit));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/manifests/routes")
    public StationManifest.Routes routes(@PathVariable String siteId,HttpServletRequest request){closed(request,Set.of("after","limit","view"));boolean leg=legView(request);UUID site=uuid(siteId),after=optionalId(request,"after");int limit=limit(request.getParameter("limit"));return execute(context->leg?workflow.routesLeg(context,site,after,limit):workflow.routes(context,site,after,limit));}
    @GetMapping("/api/v1/ops/sites/{siteId}/manifests/eligible")
    public StationManifestWorkflow.Eligible eligible(@PathVariable String siteId,HttpServletRequest request){
        closed(request,Set.of("destinationSiteId","destinationSiteVersion","originSiteVersion","linkId","linkVersion","manifestId","barcode","after","limit","view"));boolean leg=legView(request);
        UUID site=uuid(siteId),editable=optionalId(request,"manifestId"),after=optionalId(request,"after");int limit=limit(request.getParameter("limit"));
        var route=new StationSorting.RouteReference(uuid(request.getParameter("destinationSiteId")),uuid(request.getParameter("linkId")),queryVersion(request,"linkVersion"),queryVersion(request,"originSiteVersion"),queryVersion(request,"destinationSiteVersion"));
        String barcode=request.getParameter("barcode");if(barcode!=null&&!barcode.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
        return execute(context->leg?workflow.eligibleLeg(context,site,route,editable,barcode,after,limit):workflow.eligible(context,site,route,editable,barcode,after,limit));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/manifests/{manifestId}")
    public ResponseEntity<StationManifestWorkflow.Detail> detail(@PathVariable String siteId,@PathVariable String manifestId,HttpServletRequest request){
        closed(request,Set.of());UUID site=uuid(siteId),id=uuid(manifestId);var result=execute(context->workflow.detail(context,site,id));return ResponseEntity.ok().eTag("i"+result.manifest().version()).body(result);
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/manifests/commands/{key}")
    public StationManifest.Result recover(@PathVariable String siteId,@PathVariable String key,HttpServletRequest request){closed(request,Set.of());UUID site=uuid(siteId),original=uuid(key);return execute(context->workflow.recover(context,site,original));}
    @PostMapping("/api/v1/ops/sites/{siteId}/manifests")
    public ResponseEntity<StationManifest.Result> create(@PathVariable String siteId,HttpServletRequest request)throws IOException{return command(siteId,null,"CREATE",request);}
    @PostMapping("/api/v1/ops/sites/{siteId}/manifests/{manifestId}/items")
    public ResponseEntity<StationManifest.Result> replace(@PathVariable String siteId,@PathVariable String manifestId,HttpServletRequest request)throws IOException{return command(siteId,uuid(manifestId),"REPLACE",request);}
    @PostMapping("/api/v1/ops/sites/{siteId}/manifests/{manifestId}/seal")
    public ResponseEntity<StationManifest.Result> seal(@PathVariable String siteId,@PathVariable String manifestId,HttpServletRequest request)throws IOException{return command(siteId,uuid(manifestId),"SEAL",request);}
    private ResponseEntity<StationManifest.Result> command(String rawSite,UUID manifest,String operation,HttpServletRequest request)throws IOException{
        UUID site=uuid(rawSite),key=uuid(single(request,"Idempotency-Key"));long expected=version(request);
        if(operation.equals("CREATE")?expected!=0:expected<1)throw problem(400,"VALIDATION_FAILED");
        boolean leg=legView(request);JsonNode input=body(request,Set.of("route","items"),65536,leg?Set.of("view"):Set.of()),reference=input.get("route");
        fields(reference,Set.of("destinationSiteId","destinationSiteVersion","originSiteVersion","linkId","linkVersion"));
        var route=new StationSorting.RouteReference(uuid(text(reference.get("destinationSiteId"))),uuid(text(reference.get("linkId"))),number(reference.get("linkVersion")),number(reference.get("originSiteVersion")),number(reference.get("destinationSiteVersion")));
        JsonNode items=input.get("items");if(!items.isArray()||items.size()>200)throw problem(400,"VALIDATION_FAILED");var selected=new ArrayList<StationManifest.Selection>();var ids=new HashSet<UUID>();
        for(JsonNode item:items){fields(item,Set.of("parcelId","decisionId","decisionVersion","handlingVersion"));UUID parcel=uuid(text(item.get("parcelId")));long handling=number(item.get("handlingVersion"));
            if(!ids.add(parcel)||handling!=1)throw problem(400,"VALIDATION_FAILED");selected.add(new StationManifest.Selection(parcel,uuid(text(item.get("decisionId"))),number(item.get("decisionVersion")),handling));}
        selected.sort(Comparator.comparing(item->item.parcelId().toString()));var command=new StationManifest.Command(manifest,expected,route,selected);
        var result=execute(context->leg?workflow.commandLeg(context,site,key,operation,command):workflow.command(context,site,key,operation,command));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.manifest().version()).body(result);
    }
    private static UUID optionalId(HttpServletRequest request,String field){String raw=request.getParameter(field);return raw==null?null:uuid(raw);}
    private static long queryVersion(HttpServletRequest request,String field){String raw=request.getParameter(field);if(raw==null)throw problem(400,"VALIDATION_FAILED");return positive(raw);}
}
