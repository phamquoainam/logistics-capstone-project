package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.orders.api.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Reuses existing genuine Personal/Business admission and owning read checks. */
@RestController @Profile("customer")
public final class ShipmentTrackingReferenceHttp {
    private final CustomerAdmission admission;private final CustomerRequestContext requests;
    private final BusinessPreparationHttp business;private final PublicShipmentTracking tracking;
    public ShipmentTrackingReferenceHttp(CustomerAdmission admission,CustomerRequestContext requests,BusinessPreparationHttp business,PublicShipmentTracking tracking){
        this.admission=admission;this.requests=requests;this.business=business;this.tracking=tracking;
    }
    private void input(HttpServletRequest request){if(request.getQueryString()!=null || !request.getParameterMap().isEmpty() || request.getContentLengthLong()>0)throw problem(400,"VALIDATION_FAILED");}
    private UUID id(String value){try{UUID id=UUID.fromString(value);if(!id.toString().equals(value)||id.equals(new UUID(0,0)))throw new IllegalArgumentException();return id;}catch(RuntimeException invalid){throw problem(400,"VALIDATION_FAILED");}}
    @GetMapping("/api/v1/customer/shipments/{shipmentId}/tracking-reference")
    public ResponseEntity<PublicShipmentTracking.Reference> personal(@PathVariable String shipmentId,HttpServletRequest request){
        input(request);UUID shipment=id(shipmentId);var current=requests.current();
        var result=admission.execute(current.encodedAccess(),current.requestId(),Set.of(),context->{
            var access=new ShippingDrafts.Access(){
                public UUID accountId(){requireCurrent();return context.actor().accountId();}
                public UUID requestId(){requireCurrent();return context.requestId();}
                public void requireCurrent(){admission.requireCurrent(context);}
                public void meaningfulAction(){throw new IllegalStateException("TRACKING_READ_ONLY");}
            };
            return tracking.personalReference(access,shipment);
        });
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(result);
    }
    @GetMapping("/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/tracking-reference")
    public ResponseEntity<PublicShipmentTracking.Reference> organization(@PathVariable String organizationId,@PathVariable String shipmentId,HttpServletRequest request){
        input(request);UUID shipment=id(shipmentId);
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(business.execute(organizationId,a->tracking.businessReference(a,shipment)));
    }
    @ExceptionHandler(PublicShipmentTracking.Failure.class) ResponseEntity<Map<String,String>> unavailable(PublicShipmentTracking.Failure ignored){
        return ResponseEntity.status(503).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code","PUBLIC_TRACKING_UNAVAILABLE"));
    }
    @ExceptionHandler(PilotHandlingFailure.class) ResponseEntity<Map<String,String>> denied(PilotHandlingFailure failure){
        int status=failure.code()==PilotHandlingFailure.Code.RESOURCE_NOT_FOUND?404:503;
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",status==404?"RESOURCE_NOT_FOUND":"PUBLIC_TRACKING_UNAVAILABLE"));
    }
}
