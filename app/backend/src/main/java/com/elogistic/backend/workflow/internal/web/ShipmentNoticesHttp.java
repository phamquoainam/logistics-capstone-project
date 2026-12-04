package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.notifications.api.ShipmentNotices.*;
import com.elogistic.backend.orders.api.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Existing Customer/Merchant admission, source availability and exact scope.
 * No worker/producer is enabled by exposing this fail-closed HTTP boundary. */
@RestController @Profile("customer")
public final class ShipmentNoticesHttp {
    private static final String PERSONAL="/api/v1/customer/shipment-notices";
    private static final String BUSINESS="/api/v1/merchant-organizations/{organizationId}/shipment-notices";
    private final CustomerAdmission admission;private final CustomerRequestContext requests;
    private final BusinessPreparationHttp business;private final PilotShipments personalShipments;
    private final BusinessShipments businessShipments;private final ObjectProvider<ShipmentNotices> providers;private final String origin;
    public ShipmentNoticesHttp(CustomerAdmission admission,CustomerRequestContext requests,BusinessPreparationHttp business,
        PilotShipments personalShipments,BusinessShipments businessShipments,ObjectProvider<ShipmentNotices> providers,@Value("${identity.security.origin}")String origin){
        this.admission=admission;this.requests=requests;this.business=business;this.personalShipments=personalShipments;
        this.businessShipments=businessShipments;this.providers=providers;this.origin=origin;
    }
    private ShipmentNotices current(){
        var service=providers.getIfAvailable();if(service==null)throw new ShipmentNotices.Failure("NOTICE_SOURCE_UNAVAILABLE");
        service.requireSourcesAvailable();return service;
    }
    private boolean available(){
        var service=providers.getIfAvailable();if(service==null)return false;
        try{service.requireSourcesAvailable();return true;}
        catch(ShipmentNotices.Failure failure){if("NOTICE_SOURCE_UNAVAILABLE".equals(failure.getMessage()))return false;throw failure;}
    }
    private static <T>ResponseEntity<T> response(T value){return ResponseEntity.ok().headers(PublicShipmentTrackingHttp.headers()).body(value);}
    private int input(HttpServletRequest r,boolean list,boolean mutation)throws IOException{
        var origins=Collections.list(r.getHeaders("Origin"));
        if(!r.isSecure()||origins.size()>1||!origins.isEmpty()&&!origin.equals(origins.getFirst())||mutation&&origins.size()!=1)throw problem(403,"ORIGIN_REJECTED");
        var fields=list?Set.of("page","size"):Set.of();
        if(!fields.containsAll(r.getParameterMap().keySet())||r.getParameterMap().values().stream().anyMatch(v->v.length!=1)||r.getInputStream().read()!=-1)throw problem(400,"VALIDATION_FAILED");
        try{
            String raw=r.getParameter("page"),size=r.getParameter("size");
            if(size!=null&&!size.equals("20")||raw!=null&&!raw.matches("0|[1-9][0-9]{0,5}"))throw new IllegalArgumentException();
            int page=raw==null?0:Integer.parseInt(raw);if(page>100000)throw new IllegalArgumentException();return page;
        }catch(IllegalArgumentException invalid){throw problem(400,"VALIDATION_FAILED");}
    }
    private static UUID id(String raw){try{UUID value=UUID.fromString(raw);if(!value.toString().equals(raw)||value.equals(new UUID(0,0)))throw new IllegalArgumentException();return value;}catch(RuntimeException invalid){throw problem(400,"VALIDATION_FAILED");}}
    private <T>T personal(Function<InboxAccess,T> operation){return personal(operation,true);}
    private <T>T personal(Function<InboxAccess,T> operation,boolean ready){
        var request=requests.current();
        return admission.execute(request.encodedAccess(),request.requestId(),Set.of(),context->{
            var owner=new ShippingDrafts.Access(){
                public UUID accountId(){requireCurrent();return context.actor().accountId();}public UUID requestId(){requireCurrent();return context.requestId();}
                public void requireCurrent(){admission.requireCurrent(context);}public void meaningfulAction(){throw new IllegalStateException("NOTICE_NOT_SHIPMENT_MUTATION");}
            };
            var access=new InboxAccess(){
                public void requireCurrent(){owner.requireCurrent();}public UUID accountId(){return owner.accountId();}public OwnerKind ownerKind(){return OwnerKind.PERSONAL;}
                public UUID organizationId(){return null;}public boolean organizationWide(){return false;}public Set<UUID> readableFacilities(){return Set.of();}
                public void requireShipment(Source source){
                    requireCurrent();if(source.ownerKind()!=OwnerKind.PERSONAL||!accountId().equals(source.recipientId())||!accountId().equals(source.personalOwnerId())||source.organizationId()!=null||source.facilityId()!=null)throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
                    var shipment=personalShipments.get(owner,source.shipmentId());
                    if(!shipment.id().equals(source.shipmentId())||!shipment.accountId().equals(accountId()))throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
                    current().requireSourceCurrent(source);requireCurrent();
                }
            };
            requireScope(access);if(ready)current();T result=operation.apply(access);access.requireCurrent();return result;
        });
    }
    private <T>T organization(String org,Function<InboxAccess,T> operation){return organization(org,operation,true);}
    private <T>T organization(String org,Function<InboxAccess,T> operation,boolean ready){
        return business.execute(org,owner->{
            var access=new InboxAccess(){
                public void requireCurrent(){owner.requireCurrent();owner.scope().requireInitialOwner();}
                public UUID accountId(){requireCurrent();return owner.actorAccountId();}public OwnerKind ownerKind(){return OwnerKind.BUSINESS;}
                public UUID organizationId(){requireCurrent();return owner.scope().context().organizationId();}public boolean organizationWide(){requireCurrent();return owner.scope().permits("shipment.draft.read",null);}
                public Set<UUID> readableFacilities(){requireCurrent();return owner.scope().facilities("shipment.draft.read");}
                public void requireShipment(Source source){
                    requireCurrent();if(source.ownerKind()!=OwnerKind.BUSINESS||!accountId().equals(source.recipientId())||!organizationId().equals(source.organizationId()))throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
                    var shipment=businessShipments.get(owner,source.shipmentId());
                    if(!shipment.id().equals(source.shipmentId())||!shipment.organizationId().equals(organizationId())||!Objects.equals(shipment.facilityId(),source.facilityId()))throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
                    current().requireSourceCurrent(source);requireCurrent();
                }
            };
            requireScope(access);if(ready)current();T result=operation.apply(access);access.requireCurrent();return result;
        });
    }
    private void requireScope(InboxAccess access){
        access.requireCurrent();if(access.ownerKind()==OwnerKind.BUSINESS&&!access.organizationWide()&&access.readableFacilities().isEmpty())throw new ShipmentNotices.Failure("NOTICE_NOT_FOUND");
    }
    public record Scope(OwnerKind ownerKind,UUID accountId,UUID organizationId){}
    public record Inbox(String schemaVersion,Scope scope,Page notices){}
    public record Unread(String schemaVersion,Scope scope,String unread){}
    public record Read(String schemaVersion,Scope scope,Notice notice){}
    public record Capability(String schemaVersion,Scope scope,String state){}
    private static Scope scope(InboxAccess a){a.requireCurrent();return new Scope(a.ownerKind(),a.accountId(),a.organizationId());}
    @GetMapping(PERSONAL+"/capability") public ResponseEntity<Capability> personalCapability(HttpServletRequest r)throws IOException{input(r,false,false);return response(personal(a->new Capability("SHIPMENT_NOTICES_1",scope(a),available()?"READY":"SOURCE_NOT_READY"),false));}
    @GetMapping(BUSINESS+"/capability") public ResponseEntity<Capability> businessCapability(@PathVariable String organizationId,HttpServletRequest r)throws IOException{input(r,false,false);return response(organization(organizationId,a->new Capability("SHIPMENT_NOTICES_1",scope(a),available()?"READY":"SOURCE_NOT_READY"),false));}
    @GetMapping(PERSONAL) public ResponseEntity<Inbox> personalList(HttpServletRequest r)throws IOException{int page=input(r,true,false);return response(personal(a->new Inbox("SHIPMENT_NOTICES_1",scope(a),current().list(a,page))));}
    @GetMapping(BUSINESS) public ResponseEntity<Inbox> businessList(@PathVariable String organizationId,HttpServletRequest r)throws IOException{int page=input(r,true,false);return response(organization(organizationId,a->new Inbox("SHIPMENT_NOTICES_1",scope(a),current().list(a,page))));}
    @GetMapping(PERSONAL+"/unread-count") public ResponseEntity<Unread> personalUnread(HttpServletRequest r)throws IOException{input(r,false,false);return response(personal(a->new Unread("SHIPMENT_NOTICES_1",scope(a),Long.toString(current().unread(a)))));}
    @GetMapping(BUSINESS+"/unread-count") public ResponseEntity<Unread> businessUnread(@PathVariable String organizationId,HttpServletRequest r)throws IOException{input(r,false,false);return response(organization(organizationId,a->new Unread("SHIPMENT_NOTICES_1",scope(a),Long.toString(current().unread(a)))));}
    @PostMapping(PERSONAL+"/{noticeId}/read") public ResponseEntity<Read> personalRead(@PathVariable String noticeId,HttpServletRequest r)throws IOException{input(r,false,true);UUID target=id(noticeId);return response(personal(a->new Read("SHIPMENT_NOTICES_1",scope(a),current().markRead(a,target))));}
    @PostMapping(BUSINESS+"/{noticeId}/read") public ResponseEntity<Read> businessRead(@PathVariable String organizationId,@PathVariable String noticeId,HttpServletRequest r)throws IOException{input(r,false,true);UUID target=id(noticeId);return response(organization(organizationId,a->new Read("SHIPMENT_NOTICES_1",scope(a),current().markRead(a,target))));}
    @ExceptionHandler(ShipmentNotices.Failure.class) ResponseEntity<Map<String,String>> failure(ShipmentNotices.Failure failure){
        int status=switch(failure.getMessage()){case "NOTICE_NOT_FOUND","NOTICE_NOT_AUTHORIZED"->404;case "VALIDATION_FAILED"->400;default->503;};
        return ResponseEntity.status(status).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code",status==404?"RESOURCE_NOT_FOUND":status==400?"VALIDATION_FAILED":"NOTICE_SOURCE_UNAVAILABLE"));
    }
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    ResponseEntity<Map<String,String>> unavailable(org.springframework.dao.DataAccessException ignored){
        return ResponseEntity.status(503).headers(PublicShipmentTrackingHttp.headers()).body(Map.of("code","NOTICE_SOURCE_UNAVAILABLE"));
    }
}
