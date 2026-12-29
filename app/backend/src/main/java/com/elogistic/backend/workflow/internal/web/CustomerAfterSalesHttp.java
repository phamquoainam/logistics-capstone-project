package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.ShipmentFreightReads;
import com.elogistic.backend.identity.api.customer.CustomerAdmission;
import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.workflow.internal.ShipmentJourney;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
public final class CustomerAfterSalesHttp {
    private final CustomerAdmission customers;
    private final CustomerRequestContext requests;
    private final BusinessPreparationHttp business;
    private final PilotHandling handling;
    private final ShipmentJourney journey;
    private final ShipmentFreightReads freight;
    private final String origin;

    public CustomerAfterSalesHttp(CustomerAdmission customers, CustomerRequestContext requests,
            BusinessPreparationHttp business, PilotHandling handling, ShipmentJourney journey,
            ShipmentFreightReads freight, @Value("${identity.security.origin}") String origin) {
        this.customers=customers;this.requests=requests;this.business=business;this.handling=handling;
        this.journey=journey;this.freight=freight;this.origin=origin;
    }

    public record Result(UUID shipmentId,List<ShipmentJourney.Milestone> events,String freightStatus) {}

    private UUID check(String raw,HttpServletRequest request) {
        var origins=Collections.list(request.getHeaders("Origin"));
        if (!request.isSecure() || !origins.isEmpty() && !origins.equals(List.of(origin)))
            throw problem(403,"ORIGIN_REJECTED");
        if (request.getQueryString()!=null || request.getContentLengthLong()>0 || request.getHeader("Transfer-Encoding")!=null)
            throw problem(400,"VALIDATION_FAILED");
        return BusinessPreparationHttp.uuid(raw);
    }

    private ResponseEntity<Result> read(UUID shipment,Supplier<PilotHandling.Handling> owned,
                                        Runnable current,boolean seeFreight) {
        var before=owned.get();
        if (!shipment.equals(before.shipmentId()) || before.parcels().isEmpty()) throw problem(404,"RESOURCE_NOT_FOUND");
        var parcelIds=before.parcels().stream().map(PilotHandling.ParcelState::parcelId).toList();
        var events=journey.afterSales(resource->current.run(),shipment,parcelIds);
        var status=seeFreight ? freight.status(current,shipment) : null;
        if (!before.equals(owned.get())) throw problem(409,"SHIPMENT_CHANGED");
        current.run();
        return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(new Result(shipment,events,status));
    }

    @GetMapping("/api/v1/customer/shipments/{shipmentId}/after-sales")
    public ResponseEntity<Result> personal(@PathVariable String shipmentId,HttpServletRequest request) {
        var id=check(shipmentId,request);
        var session=requests.current();
        return customers.execute(session.encodedAccess(),session.requestId(),Set.of(),context->{
            var access=new ShippingDrafts.Access(){
                public UUID accountId(){requireCurrent();return context.actor().accountId();}
                public UUID requestId(){requireCurrent();return context.requestId();}
                public void requireCurrent(){customers.requireCurrent(context);}
                public void meaningfulAction(){throw new IllegalStateException("READ_ONLY");}
            };
            return read(id,()->handling.self(access,id),access::requireCurrent,true);
        });
    }

    @GetMapping("/api/v1/merchant-organizations/{organizationId}/shipments/{shipmentId}/after-sales")
    public ResponseEntity<Result> organization(@PathVariable String organizationId,@PathVariable String shipmentId,
                                               HttpServletRequest request) {
        var id=check(shipmentId,request);
        return business.execute(organizationId,access->{
            boolean monetary=access.scope().permits("shipment.finance.read",null);
            return read(id,()->handling.businessSelf(access,id),()->{
                access.requireCurrent();
                if (monetary && !access.scope().permits("shipment.finance.read",null)) throw problem(404,"RESOURCE_NOT_FOUND");
            },monetary);
        });
    }

    @ExceptionHandler({com.elogistic.backend.workflow.internal.CustomerDeliveryTracking.Unavailable.class,
            org.springframework.dao.DataAccessException.class,IllegalStateException.class})
    ResponseEntity<?> unavailable() {
        return ResponseEntity.status(503).headers(PublicShipmentTrackingHttp.headers())
                .body(Map.of("code","TRACKING_SOURCE_UNAVAILABLE"));
    }

    @ExceptionHandler(PilotHandlingFailure.class)
    ResponseEntity<?> failure(PilotHandlingFailure e) {
        boolean missing=e.code()==PilotHandlingFailure.Code.RESOURCE_NOT_FOUND;
        return ResponseEntity.status(missing?404:503).headers(PublicShipmentTrackingHttp.headers())
                .body(Map.of("code",missing?"RESOURCE_NOT_FOUND":"TRACKING_SOURCE_UNAVAILABLE"));
    }
}
