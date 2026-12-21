package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.workflow.internal.CustomerLinehaulTracking;
import com.elogistic.backend.workflow.internal.CustomerDeliveryTracking;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Private projection of committed handover facts. No command or source activation. */
@RestController @Profile("customer")
public final class CustomerLinehaulTrackingHttp {
    private final CustomerAdmission admission;
    private final CustomerRequestContext requests;
    private final BusinessPreparationHttp business;
    private final PilotHandling handling;
    private final ObjectProvider<CustomerLinehaulTracking> providers;
    private final ObjectProvider<CustomerDeliveryTracking> deliveryProviders;
    private final String origin;
    public CustomerLinehaulTrackingHttp(CustomerAdmission admission, CustomerRequestContext requests,
        BusinessPreparationHttp business, PilotHandling handling, ObjectProvider<CustomerLinehaulTracking> providers, ObjectProvider<CustomerDeliveryTracking> deliveryProviders,
        @Value("${identity.security.origin}") String origin) {
        this.admission=admission;this.requests=requests;this.business=business;this.handling=handling;this.providers=providers;this.deliveryProviders=deliveryProviders;this.origin=origin;
    }
    public record Timeline(String schemaVersion, UUID shipmentId, List<CustomerLinehaulTracking.Milestone> events, UUID nextEventId) {
        public Timeline { events=List.copyOf(events); }
    }
    public record DeliveryTimeline(String schemaVersion, UUID shipmentId, List<CustomerDeliveryTracking.Milestone> events,
                                   UUID nextEventId, CustomerDeliveryTracking.Completion completion) {
        public DeliveryTimeline { events=List.copyOf(events); }
    }
    private record Query(UUID afterEvent, int limit, boolean lifecycle, boolean delivery) {}
    private Query input(HttpServletRequest request) throws IOException {
        var origins=Collections.list(request.getHeaders("Origin"));
        if(!request.isSecure()||origins.size()>1||!origins.isEmpty()&&!origin.equals(origins.getFirst()))throw problem(403,"ORIGIN_REJECTED");
        if(!Set.of("afterEvent","limit","schemaVersion").containsAll(request.getParameterMap().keySet())
            ||request.getParameterMap().values().stream().anyMatch(v->v.length!=1)||request.getInputStream().read()!=-1)throw problem(400,"VALIDATION_FAILED");
        String raw=request.getParameter("limit");int limit=20;
        if(raw!=null){if(!raw.matches("[1-9]|[1-4][0-9]|50"))throw problem(400,"VALIDATION_FAILED");limit=Integer.parseInt(raw);}
        String schema=request.getParameter("schemaVersion");
        if(schema!=null&&!Set.of("PRIVATE_LINEHAUL_TRACKING_1","PRIVATE_LINEHAUL_TRACKING_2","PRIVATE_DELIVERY_TRACKING_1").contains(schema))throw problem(400,"VALIDATION_FAILED");
        String cursor=request.getParameter("afterEvent");
        return new Query(cursor==null?null:id(cursor),limit,"PRIVATE_LINEHAUL_TRACKING_2".equals(schema),"PRIVATE_DELIVERY_TRACKING_1".equals(schema));
    }
    private static UUID id(String raw) {
        try{UUID value=UUID.fromString(raw);if(!value.toString().equals(raw)||value.equals(new UUID(0,0)))throw new IllegalArgumentException();return value;}
        catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
    }
    private CustomerLinehaulTracking current() {
        var service=providers.getIfAvailable();if(service==null)throw new CustomerLinehaulTracking.Unavailable();return service;
    }
    private CustomerDeliveryTracking currentDelivery() {
        var service=deliveryProviders.getIfAvailable();if(service==null)throw new CustomerDeliveryTracking.Unavailable();return service;
    }
    private static ResponseEntity<DeliveryTimeline> deliveryResponse(UUID shipment,CustomerDeliveryTracking.Page page) {
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(new DeliveryTimeline(
            "PRIVATE_DELIVERY_TRACKING_1",shipment,page.events(),page.nextEventId(),page.completion()));
    }
    private static ResponseEntity<Timeline> response(UUID shipment, CustomerLinehaulTracking.Page page, boolean lifecycle) {
        UUID next=page.nextPosition()==null?null:page.events().getLast().id();
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers())
            .body(new Timeline(lifecycle?"PRIVATE_LINEHAUL_TRACKING_2":"PRIVATE_LINEHAUL_TRACKING_1",shipment,page.events(),next));
    }
    @GetMapping("/api/v1/customer/shipments/{shipmentId}/tracking")
    public ResponseEntity<?> personal(@PathVariable String shipmentId,HttpServletRequest request) throws IOException {
        Query query=input(request);UUID shipment=id(shipmentId);var current=requests.current();
        return admission.execute(current.encodedAccess(),current.requestId(),Set.of(),context->{
            var access=new ShippingDrafts.Access(){
                public UUID accountId(){requireCurrent();return context.actor().accountId();}
                public UUID requestId(){requireCurrent();return context.requestId();}
                public void requireCurrent(){admission.requireCurrent(context);}
                public void meaningfulAction(){throw new IllegalStateException("TRACKING_READ_ONLY");}
            };
            // Owning resource denial precedes provider availability and cursor lookup.
            handling.self(access,shipment);access.requireCurrent();
            if(query.delivery()){
                var page=currentDelivery().personalAfter(access,shipment,query.afterEvent(),query.limit());
                handling.self(access,shipment);access.requireCurrent();return deliveryResponse(shipment,page);
            }
            var service=current();var page=query.lifecycle()?service.personalLifecycleAfter(access,shipment,query.afterEvent(),query.limit())
                :service.personalAfter(access,shipment,query.afterEvent(),query.limit());
            handling.self(access,shipment);access.requireCurrent();return response(shipment,page,query.lifecycle());
        });
    }
    @GetMapping("/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/tracking")
    public ResponseEntity<?> organization(@PathVariable String organizationId,@PathVariable String shipmentId,HttpServletRequest request) throws IOException {
        Query query=input(request);UUID shipment=id(shipmentId);
        return business.execute(organizationId,access->{
            handling.businessSelf(access,shipment);access.requireCurrent();
            if(query.delivery()){
                var page=currentDelivery().businessAfter(access,shipment,query.afterEvent(),query.limit());
                handling.businessSelf(access,shipment);access.requireCurrent();return deliveryResponse(shipment,page);
            }
            var service=current();var page=query.lifecycle()?service.businessLifecycleAfter(access,shipment,query.afterEvent(),query.limit())
                :service.businessAfter(access,shipment,query.afterEvent(),query.limit());
            handling.businessSelf(access,shipment);access.requireCurrent();return response(shipment,page,query.lifecycle());
        });
    }
    @ExceptionHandler({CustomerLinehaulTracking.InvalidCursor.class,CustomerDeliveryTracking.InvalidCursor.class})
    ResponseEntity<Map<String,String>> invalidCursor(){return failure(400,"TRACKING_CURSOR_INVALID");}
    @ExceptionHandler({CustomerLinehaulTracking.Unavailable.class,CustomerDeliveryTracking.Unavailable.class,org.springframework.dao.DataAccessException.class})
    ResponseEntity<Map<String,String>> unavailable(){return failure(503,"TRACKING_SOURCE_UNAVAILABLE");}
    @ExceptionHandler(PilotHandlingFailure.class)
    ResponseEntity<Map<String,String>> handling(PilotHandlingFailure rejected){
        boolean missing=rejected.code()==PilotHandlingFailure.Code.RESOURCE_NOT_FOUND;
        return failure(missing?404:503,missing?"RESOURCE_NOT_FOUND":"TRACKING_SOURCE_UNAVAILABLE");
    }
    private static ResponseEntity<Map<String,String>> failure(int status,String code){return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",code));}
}
