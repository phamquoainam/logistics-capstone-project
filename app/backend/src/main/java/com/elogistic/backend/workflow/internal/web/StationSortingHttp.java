package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationInventory;
import com.elogistic.backend.dispatch.api.StationNetworkRoutes;
import com.elogistic.backend.dispatch.api.StationSorting;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.merchant.api.CoverageAdministration;
import com.elogistic.backend.workflow.internal.StationSortingWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Closed Station commands behind the existing native Operations Origin/CSRF/session guard. */
@RestController @Profile("customer & identity")
public final class StationSortingHttp {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OperationalStaffAdmission admission;
    private final StaffRequestContext requests;
    private final StationSortingWorkflow workflow;
    public StationSortingHttp(OperationalStaffAdmission admission,@Qualifier("operationsRequests")StaffRequestContext requests,StationSortingWorkflow workflow) {
        this.admission=admission;this.requests=requests;this.workflow=workflow;
    }
    private <T>T execute(Function<OperationalStaffAdmission.Context,T> action) {
        var request=requests.current();
        try{return admission.execute(request.encodedAccess(),request.requestId(),action);}
        catch(StationSorting.Failure failure){throw sortingProblem(failure.code());}
        catch(StationInventory.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case INVENTORY_UNAVAILABLE->503;
        },failure.code().name());}
        catch(StationNetworkRoutes.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case ROUTE_STALE->412;case ROUTE_UNAVAILABLE->503;
        },failure.code().name());}
        catch(CoverageAdministration.Failure unavailable){throw problem(503,"ROUTE_UNAVAILABLE");}
        catch(org.springframework.dao.DataAccessException unavailable){
            // A deferred owner guard can fail after the port returned, at physical commit.
            // Accept only the finite owner code on the first SQL error line; never expose SQL.
            for(Throwable cause=unavailable;cause!=null;cause=cause.getCause())if(cause instanceof java.sql.SQLException sql){
                String first=Objects.toString(sql.getMessage(),"").lines().findFirst().orElse("");
                for(var code:StationSorting.Code.values())if(first.equals("ERROR: "+code.name()))throw sortingProblem(code);
            }
            throw problem(503,"SORTING_UNAVAILABLE");
        }
        catch(IllegalStateException unavailable){throw problem(503,"SORTING_UNAVAILABLE");}
        catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
    }
    static CustomerProfileHttp.HttpProblem sortingProblem(StationSorting.Code code){
        return problem(switch(code){
            case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;
            case PRECONDITION_STALE,ROUTE_STALE->412;case IDEMPOTENCY_CONFLICT,STATE_CONFLICT->409;
            case ROUTE_UNAVAILABLE,SORTING_UNAVAILABLE->503;
        },code.name());
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/sorting")
    public StationSortingWorkflow.Page list(@PathVariable String siteId,HttpServletRequest request) {
        closed(request,Set.of("barcode","limit","after"));UUID site=uuid(siteId);
        String barcode=request.getParameter("barcode");
        if(barcode!=null&&!barcode.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
        int limit=limit(request.getParameter("limit"));String rawAfter=request.getParameter("after");
        UUID after=rawAfter==null?null:uuid(rawAfter);
        return execute(c->workflow.list(c,site,barcode,after,limit));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/sorting/{parcelId}")
    public StationSortingWorkflow.Item detail(@PathVariable String siteId,@PathVariable String parcelId,HttpServletRequest request) {
        closed(request,Set.of());UUID site=uuid(siteId),parcel=uuid(parcelId);return execute(c->workflow.detail(c,site,parcel));
    }
    static boolean legView(HttpServletRequest request){
        var values=request.getParameterMap().get("view");if(values==null)return false;
        if(values.length!=1||!"LEG_2".equals(values[0]))throw problem(400,"VALIDATION_FAILED");return true;
    }
    @GetMapping(value="/api/v1/ops/sites/{siteId}/sorting",params="view=LEG_2")
    public StationSortingWorkflow.LegPage listLeg(@PathVariable String siteId,HttpServletRequest request){
        closed(request,Set.of("view","barcode","limit","after"));if(!legView(request))throw problem(400,"VALIDATION_FAILED");UUID site=uuid(siteId);
        String barcode=request.getParameter("barcode");if(barcode!=null&&!barcode.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
        int limit=limit(request.getParameter("limit"));String raw=request.getParameter("after");UUID after=raw==null?null:uuid(raw);
        return execute(c->workflow.listLeg(c,site,barcode,after,limit));
    }
    @GetMapping(value="/api/v1/ops/sites/{siteId}/sorting/{parcelId}",params="view=LEG_2")
    public StationSortingWorkflow.LegItem detailLeg(@PathVariable String siteId,@PathVariable String parcelId,HttpServletRequest request){
        closed(request,Set.of("view"));if(!legView(request))throw problem(400,"VALIDATION_FAILED");UUID site=uuid(siteId),parcel=uuid(parcelId);
        return execute(c->workflow.detailLeg(c,site,parcel));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/sorting/{parcelId}/history")
    public StationSorting.History history(@PathVariable String siteId,@PathVariable String parcelId,HttpServletRequest request) {
        closed(request,Set.of("beforeVersion","limit","view"));legView(request);UUID site=uuid(siteId),parcel=uuid(parcelId);
        String raw=request.getParameter("beforeVersion");Long before=raw==null?null:positive(raw);
        int limit=limit(request.getParameter("limit"));return execute(c->workflow.history(c,site,parcel,before,limit));
    }
    @PostMapping("/api/v1/ops/sites/{siteId}/sorting-decisions")
    public ResponseEntity<StationSorting.Result> confirm(@PathVariable String siteId,HttpServletRequest request)throws IOException {
        UUID site=uuid(siteId),key=uuid(single(request,"Idempotency-Key"));long expected=version(request);
        boolean leg=legView(request);if(leg&&expected>9007199254740990L)throw problem(400,"VALIDATION_FAILED");
        JsonNode input=body(request,Set.of("parcelId","handlingVersion","route","reason"),16384,leg?Set.of("view"):Set.of());
        UUID parcel=uuid(text(input.get("parcelId")));long handling=number(input.get("handlingVersion"));
        JsonNode route=input.get("route");fields(route,Set.of("destinationSiteId","destinationSiteVersion","originSiteVersion","linkId","linkVersion"));
        var reference=new StationSorting.RouteReference(uuid(text(route.get("destinationSiteId"))),uuid(text(route.get("linkId"))),
            number(route.get("linkVersion")),number(route.get("originSiteVersion")),number(route.get("destinationSiteVersion")));
        JsonNode reason=input.get("reason");if(!reason.isNull()&&!reason.isString())throw problem(400,"VALIDATION_FAILED");
        var command=new StationSorting.Command(parcel,handling,reference,expected,reason.isNull()?null:reason.asString());
        var result=execute(c->leg?workflow.confirmLeg(c,site,key,command):workflow.confirm(c,site,key,command));
        return ResponseEntity.status(result.receipt().replayed()?200:201).eTag("i"+result.decision().version()).body(result);
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/commands/{key}")
    public StationSorting.Result recover(@PathVariable String siteId,@PathVariable String key,HttpServletRequest request) {
        closed(request,Set.of("view"));legView(request);UUID site=uuid(siteId),original=uuid(key);return execute(c->workflow.recover(c,site,original));
    }
    static void closed(HttpServletRequest request,Set<String> keys) {
        if(request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null
            ||!keys.containsAll(request.getParameterMap().keySet())||request.getParameterMap().values().stream().anyMatch(v->v.length!=1))throw problem(400,"VALIDATION_FAILED");
    }
    static void fields(JsonNode input,Set<String> fields) {
        if(input==null||!input.isObject()||!input.propertyNames().equals(fields))throw problem(400,"VALIDATION_FAILED");
    }
    private static JsonNode body(HttpServletRequest request,Set<String> fields)throws IOException {return body(request,fields,16384);}
    static JsonNode body(HttpServletRequest request,Set<String> fields,int maxBytes)throws IOException {
        return body(request,fields,maxBytes,Set.of());
    }
    static JsonNode body(HttpServletRequest request,Set<String> fields,int maxBytes,Set<String> queryKeys)throws IOException {
        var input = strictObject(request, maxBytes, queryKeys).input();
        fields(input, fields);
        return input;
    }
    record ParsedObject(JsonNode input, int bytes) {}
    static ParsedObject strictObject(HttpServletRequest request,int maxBytes,Set<String> queryKeys)throws IOException {
        if(!queryKeys.containsAll(request.getParameterMap().keySet())||request.getParameterMap().values().stream().anyMatch(v->v.length!=1)||request.getContentType()==null
            ||!request.getContentType().split(";",2)[0].equalsIgnoreCase("application/json")||request.getHeader("Content-Encoding")!=null)throw problem(400,"VALIDATION_FAILED");
        byte[] bytes=request.getInputStream().readNBytes(maxBytes+1);
        if(bytes.length>maxBytes)throw problem(400,"VALIDATION_FAILED");
        try {JsonNode input=JSON.readTree(bytes);if(input==null||!input.isObject())throw problem(400,"VALIDATION_FAILED");return new ParsedObject(input, bytes.length);}
        catch(tools.jackson.core.JacksonException malformed){throw problem(400,"VALIDATION_FAILED");}
    }
    static String text(JsonNode value){if(value==null||!value.isString())throw problem(400,"VALIDATION_FAILED");return value.asString();}
    static long number(JsonNode value){if(value==null||!value.isIntegralNumber()||!value.canConvertToLong()||value.asLong()<1)throw problem(400,"VALIDATION_FAILED");return value.asLong();}
    static long positive(String value){try{if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException();return Long.parseLong(value);}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}}
    static int limit(String raw){if(raw==null)return 25;long value=positive(raw);if(value>50)throw problem(400,"VALIDATION_FAILED");return (int)value;}
    static String single(HttpServletRequest request,String name){var values=Collections.list(request.getHeaders(name));if(values.size()!=1)throw problem(400,"VALIDATION_FAILED");return values.getFirst();}
    static long version(HttpServletRequest request){
        if(request.getHeader("If-Match")==null)throw problem(428,"PRECONDITION_REQUIRED");
        String value=single(request,"If-Match");if(!value.matches("\"i(?:0|[1-9][0-9]{0,18})\""))throw problem(400,"VALIDATION_FAILED");
        try{return Long.parseLong(value.substring(2,value.length()-1));}catch(NumberFormatException invalid){throw problem(400,"VALIDATION_FAILED");}
    }
    static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException|NullPointerException invalid){throw problem(400,"VALIDATION_FAILED");}}
}
