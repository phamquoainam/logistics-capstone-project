package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.dispatch.api.OperationalStationIntake.SiteAccess;
import com.elogistic.backend.workflow.internal.OperationsShipmentRegister;
import com.elogistic.backend.workflow.internal.OperationsSiteRead;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;
import static com.elogistic.backend.workflow.internal.web.StationSortingHttp.*;

@RestController
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
@RequestMapping("/api/v1/ops/sites/{siteId}/shipment-register")
public final class OperationsShipmentRegisterHttp {
    private static final Set<String> STATES=Set.of("BOOKED","ACCEPTED","HANDED_OVER","IN_TRANSIT","RECEIVED",
            "OUT_FOR_DELIVERY","DELIVERY_FAILED","REATTEMPT","HANDBACK","RETURNING","RETURNED","DELIVERED",
            "CANCELLED","PARTIAL","UNKNOWN","HOLD");
    private final StaffRequestContext requests;
    private final OperationsSiteRead sites;
    private final OperationsShipmentRegister register;

    public OperationsShipmentRegisterHttp(@Qualifier("operationsRequests") StaffRequestContext requests,
            OperationsSiteRead sites,OperationsShipmentRegister register) {
        this.requests=requests;this.sites=sites;this.register=register;
    }

    private <T> ResponseEntity<T> read(UUID site,BiFunction<Context,SiteAccess,T> work) {
        try {
            return ResponseEntity.ok().header("Cache-Control","no-store").body(sites.execute(requests.current(),site,work));
        } catch (IdentityCommandFailure expired) {throw problem(401,"SESSION_INVALID");}
        catch (SecurityException denied) {throw problem(403,"AUTHORITY_REQUIRED");}
        catch (org.springframework.dao.DataAccessException | IllegalStateException missing) {
            throw problem(503,"SHIPMENT_REGISTER_UNAVAILABLE");
        }
    }

    @GetMapping
    public ResponseEntity<OperationsShipmentRegister.Page> page(@PathVariable String siteId,HttpServletRequest request) {
        closed(request,Set.of("limit","after","status","query"));
        int size=limit(request.getParameter("limit"));
        String status=request.getParameter("status"),query=request.getParameter("query");
        if (status!=null && !STATES.contains(status)) throw problem(400,"VALIDATION_FAILED");
        UUID after=request.getParameter("after")==null?null:uuid(request.getParameter("after"));
        boolean label=query!=null && query.startsWith("AP-P-");
        if(query!=null && query.matches("AP-(SIM|P)-[a-f0-9]{32}"))
            query=query.substring(query.lastIndexOf('-')+1).replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})","$1-$2-$3-$4-$5");
        UUID id=query==null?null:uuid(query);
        return read(uuid(siteId),(context,site)->register.page(context,site,label?null:id,label?id:null,status,after,size));
    }

    @GetMapping("/{shipmentId}")
    public ResponseEntity<OperationsShipmentRegister.Detail> detail(@PathVariable String siteId,
            @PathVariable String shipmentId,HttpServletRequest request) {
        closed(request,Set.of());
        var id=uuid(shipmentId);
        return read(uuid(siteId),(context,site)->register.detail(context,site,id)
                .orElseThrow(()->problem(404,"RESOURCE_NOT_FOUND")));
    }
}
