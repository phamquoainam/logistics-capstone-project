package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.StationInventory;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.StationInventoryQueries;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController @Profile("customer")
public final class StationInventoryHttp {
    private final OperationalStaffAdmission admission;
    private final StaffRequestContext requests;
    private final StationInventoryQueries queries;
    public StationInventoryHttp(OperationalStaffAdmission admission,@Qualifier("operationsRequests")StaffRequestContext requests,StationInventoryQueries queries){this.admission=admission;this.requests=requests;this.queries=queries;}
    private <T>T execute(Function<OperationalStaffAdmission.Context,T> work){
        var request=requests.current();
        try{return admission.execute(request.encodedAccess(),request.requestId(),work);}
        catch(StationInventory.Failure failure){throw problem(switch(failure.code()){
            case VALIDATION_FAILED->400;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case INVENTORY_UNAVAILABLE->503;
        },failure.code().name());}
        catch(org.springframework.dao.DataAccessException unavailable){throw problem(503,"INVENTORY_UNAVAILABLE");}
        catch(IllegalStateException unavailable){throw problem(503,"INVENTORY_UNAVAILABLE");}
        catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/inventory")
    public StationInventoryQueries.Page list(@PathVariable String siteId,HttpServletRequest request){
        closed(request,Set.of("barcode","limit","after"));UUID site=uuid(siteId);
        String barcode=request.getParameter("barcode"),rawLimit=request.getParameter("limit"),rawAfter=request.getParameter("after");
        if(barcode!=null&&!barcode.matches("AP-P-[0-9a-f]{32}"))throw problem(400,"VALIDATION_FAILED");
        int limit=25;
        if(rawLimit!=null){if(!rawLimit.matches("[1-9][0-9]{0,2}"))throw problem(400,"VALIDATION_FAILED");limit=Integer.parseInt(rawLimit);if(limit>100)throw problem(400,"VALIDATION_FAILED");}
        UUID after=rawAfter==null?null:uuid(rawAfter);int pageSize=limit;
        return execute(c->queries.list(c,site,barcode,after,pageSize));
    }
    @GetMapping("/api/v1/ops/sites/{siteId}/inventory/{parcelId}")
    public StationInventoryQueries.Item detail(@PathVariable String siteId,@PathVariable String parcelId,HttpServletRequest request){
        closed(request,Set.of());UUID site=uuid(siteId),parcel=uuid(parcelId);return execute(c->queries.detail(c,site,parcel));
    }
    private static void closed(HttpServletRequest request,Set<String> keys){
        if(request.getContentLengthLong()>0||request.getHeader("Transfer-Encoding")!=null
            ||!keys.containsAll(request.getParameterMap().keySet())
            ||request.getParameterMap().values().stream().anyMatch(v->v.length!=1))throw problem(400,"VALIDATION_FAILED");
    }
    private static UUID uuid(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}}
}
