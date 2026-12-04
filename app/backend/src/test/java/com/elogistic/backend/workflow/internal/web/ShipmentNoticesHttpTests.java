package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.notifications.api.ShipmentNotices;
import com.elogistic.backend.notifications.api.ShipmentNotices.*;
import com.elogistic.backend.orders.api.*;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit boundary fixtures, not genuine source/Identity/runtime acceptance. */
class ShipmentNoticesHttpTests {
    static final String ORIGIN="https://localhost:19443",PATH="/api/v1/customer/shipment-notices";
    static final UUID ACTOR=UUID.randomUUID(),ORG=UUID.randomUUID(),SITE=UUID.randomUUID(),SHIPMENT=UUID.randomUUID(),NOTICE=UUID.randomUUID();
    static final Instant PUBLISHED=Instant.parse("2026-12-04T00:00:00Z");
    @SuppressWarnings("unchecked") static <T>T port(Class<T> type,BiFunction<String,Object[],Object> call){return (T)Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(p,m,args)->call.apply(m.getName(),args));}
    final class Admission implements CustomerAdmission {
        Context active;boolean revoked;
        public <T>T execute(String encoded,UUID request,Set<UUID> refs,Function<Context,T> work){
            var subject=new Subject(ACTOR,"Synthetic customer","customer@example.invalid",1,true);
            active=new Context(request,UUID.randomUUID(),subject,Map.of(ACTOR,subject));
            try{requireCurrent(active);return work.apply(active);}finally{active=null;}
        }
        public void requireCurrent(Context context){if(revoked||context==null||context!=active)throw CustomerProfileHttp.problem(401,"SESSION_INVALID");}
        public void meaningfulAction(Context context){throw new AssertionError("NOTICE_CANNOT_MUTATE_SHIPMENT_ACTION");}
    }
    final Admission admission=new Admission();boolean ready=true,initialOwner=true,wide=true,foreignRecipient,foreignOrg,foreignSite,sourceDenied,storageFailed,mismatchedShipment;int storeCalls,sourceReads,shipmentReads;Instant readAt;
    final BusinessWorkspaces workspaces=port(BusinessWorkspaces.class,(name,args)->switch(name){
        case "references"->Set.of(ACTOR);
        case "inOrganization"->{
            var access=(BusinessWorkspaces.Access)args[0];access.requireCurrent();
            if(!ORG.equals(args[1]))throw new BusinessWorkspaces.Failure("BUSINESS_CONTEXT_UNAVAILABLE");
            var scope=new BusinessWorkspaces.Scope(){
                public BusinessWorkspaces.Context context(){requireCurrent();return new BusinessWorkspaces.Context(ORG,"Synthetic Merchant",UUID.randomUUID(),"OWNER",List.of("dashboard.read","shipment.draft.read"),1);}
                public void requireCurrent(){access.requireCurrent();}
                public void requireInitialOwner(){requireCurrent();if(!initialOwner)throw new BusinessWorkspaces.Failure("BUSINESS_CONTEXT_UNAVAILABLE");}
                public boolean permits(String permission,UUID site){requireCurrent();return wide||SITE.equals(site);}
                public void requireActiveFacility(UUID site){requireCurrent();if(!SITE.equals(site))throw new BusinessWorkspaces.Failure("BUSINESS_CONTEXT_UNAVAILABLE");}
                public Set<UUID> facilities(String permission){requireCurrent();return Set.of(SITE);}
            };
            @SuppressWarnings("unchecked") var operation=(Function<BusinessWorkspaces.Scope,?>)args[2];yield operation.apply(scope);
        }
        default->throw new AssertionError(name);
    });
    final ShipmentNotices notices=new ShipmentNotices(){
        public void requireSourcesAvailable(){if(!ready)throw new Failure("NOTICE_SOURCE_UNAVAILABLE");}
        public void requireSourceCurrent(Source source){sourceReads++;if(sourceDenied)throw new Failure("NOTICE_NOT_FOUND");}
        Source source(InboxAccess access){return new Source(UUID.randomUUID(),SourceKind.TRANSFER,SHIPMENT,access.ownerKind(),access.ownerKind()==OwnerKind.PERSONAL?ACTOR:null,access.ownerKind()==OwnerKind.PERSONAL?null:foreignOrg?UUID.randomUUID():ORG,access.ownerKind()==OwnerKind.PERSONAL?null:foreignSite?UUID.randomUUID():SITE,foreignRecipient?UUID.randomUUID():ACTOR,Type.HANDOVER);}
        public UUID enqueue(SourceAdmission a,Source e){throw new AssertionError("NO_SOURCE_MUTATION");}
        public Outcome publish(SourceAdmission a,Source e){throw new AssertionError("NO_PUBLICATION_MUTATION");}
        public Page list(InboxAccess a,int page){storeCalls++;if(storageFailed)throw new org.springframework.dao.DataAccessResourceFailureException("private SQL context must stay internal");a.requireShipment(source(a));return new Page(List.of(new Notice(NOTICE,SHIPMENT,Type.HANDOVER,PUBLISHED,readAt)),page,20,false);}
        public long unread(InboxAccess a){storeCalls++;a.requireShipment(source(a));return readAt==null?1:0;}
        public Notice markRead(InboxAccess a,UUID id){storeCalls++;a.requireShipment(source(a));if(!id.equals(NOTICE))throw new Failure("NOTICE_NOT_FOUND");if(readAt==null)readAt=PUBLISHED.plusSeconds(5);return new Notice(id,SHIPMENT,Type.HANDOVER,PUBLISHED,readAt);}
    };
    MockMvc mvc;DefaultListableBeanFactory provider;
    @BeforeEach void setup(){
        provider=new DefaultListableBeanFactory();provider.registerSingleton("notices",notices);
        var requests=(CustomerRequestContext)()->new CustomerRequestContext.Request(UUID.randomUUID(),"explicit-component-admission-fixture");
        var business=new BusinessPreparationHttp(admission,requests,workspaces,null,null);
        var personal=port(PilotShipments.class,(name,args)->{
            assertEquals("get",name);((ShippingDrafts.Access)args[0]).requireCurrent();shipmentReads++;
            return new PilotShipments.Shipment(mismatchedShipment?UUID.randomUUID():SHIPMENT,ACTOR,"unused",null,1,"CONFIRMED","NOT_ACCEPTED",null,null,0,PUBLISHED,List.of());
        });
        var merchant=port(BusinessShipments.class,(name,args)->{
            assertEquals("get",name);((BusinessPreparations.Access)args[0]).requireCurrent();shipmentReads++;
            return new BusinessShipments.Shipment(mismatchedShipment?UUID.randomUUID():SHIPMENT,ORG,SITE,ACTOR,"unused",null,1,"CONFIRMED","NOT_ACCEPTED",null,null,0,PUBLISHED,List.of());
        });
        mvc=MockMvcBuilders.standaloneSetup(new ShipmentNoticesHttp(admission,requests,business,personal,merchant,provider.getBeanProvider(ShipmentNotices.class),ORIGIN)).setControllerAdvice(new OnboardingHttpErrors()).build();
    }
    String business(){return "/api/v1/merchant-organizations/"+ORG+"/shipment-notices";}
    org.springframework.mock.web.MockHttpServletResponse get(String path)throws Exception{return mvc.perform(MockMvcRequestBuilders.get(path).secure(true)).andReturn().getResponse();}
    @Test void missingOrUnverifiedSourceNeverReturnsAnEmptyInboxOrZeroBadge()throws Exception{
        ready=false;var capability=get(PATH+"/capability");assertEquals(200,capability.getStatus());assertTrue(capability.getContentAsString().contains("SOURCE_NOT_READY"));assertFalse(capability.getContentAsString().contains("unread"));
        assertEquals(503,get(PATH).getStatus());assertEquals(503,get(PATH+"/unread-count").getStatus());assertEquals(0,storeCalls);
        ready=true;storageFailed=true;var unavailable=get(PATH);assertEquals(503,unavailable.getStatus());assertFalse(unavailable.getContentAsString().contains("private SQL context"));storeCalls=0;
        provider.destroySingleton("notices");assertTrue(get(PATH+"/capability").getContentAsString().contains("SOURCE_NOT_READY"));assertEquals(503,get(PATH).getStatus());assertEquals(0,storeCalls);
    }
    @Test void personalInboxRechecksIdentityShipmentAndSourceBeforeReadAndMutation()throws Exception{
        assertEquals(200,get(PATH).getStatus());assertEquals(1,sourceReads);assertEquals(1,shipmentReads);
        assertEquals(200,get(PATH+"/unread-count").getStatus());assertEquals(2,sourceReads);
        admission.revoked=true;assertEquals(401,get(PATH).getStatus());assertEquals(2,storeCalls);
    }
    @Test void businessRequiresInitialOwnerAndExactFacilityReadNotRoleLabel()throws Exception{
        wide=false;assertEquals(200,get(business()).getStatus());
        initialOwner=false;assertEquals(404,get(business()).getStatus());assertEquals(404,get(business()+"/capability").getStatus());assertEquals(1,storeCalls);
    }
    @Test void foreignRecipientOrganizationAndScopeAreDeniedWithoutStaleData()throws Exception{
        assertEquals(200,get(business()).getStatus());foreignOrg=true;assertEquals(404,get(business()).getStatus());foreignOrg=false;
        foreignSite=true;assertEquals(404,get(business()).getStatus());foreignSite=false;
        foreignRecipient=true;assertEquals(404,get(business()).getStatus());foreignRecipient=false;
        assertEquals(404,get("/api/v1/merchant-organizations/"+UUID.randomUUID()+"/shipment-notices").getStatus());
        mismatchedShipment=true;assertEquals(404,get(PATH).getStatus());assertEquals(404,get(business()).getStatus());mismatchedShipment=false;
        sourceDenied=true;assertEquals(404,get(PATH).getStatus());assertEquals(404,get(PATH+"/unread-count").getStatus());
        var denied=mvc.perform(post(PATH+"/"+NOTICE+"/read").secure(true).header("Origin",ORIGIN)).andReturn().getResponse();assertEquals(404,denied.getStatus());assertNull(readAt);
    }
    @Test void strictQueriesBodyOriginAndIdentifiersRejectBeforeStore()throws Exception{
        for(String suffix:List.of("?accountId="+ACTOR,"?page=0&page=1","?page=-1","?page=100001","?size=50"))assertEquals(400,get(PATH+suffix).getStatus());
        assertEquals(403,mvc.perform(MockMvcRequestBuilders.get(PATH)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(post(PATH+"/"+NOTICE+"/read").secure(true)).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(post(PATH+"/"+NOTICE+"/read").secure(true).header("Origin",ORIGIN).content("{}")).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(post(PATH+"/invalid/read").secure(true).header("Origin",ORIGIN)).andReturn().getResponse().getStatus());assertEquals(0,storeCalls);
    }
    @Test void scopeBoundMetadataAndIdempotentReadDoNotExposeSourceOrPrivateFacts()throws Exception{
        var page=get(business());String body=page.getContentAsString();assertTrue(body.contains(ORG.toString()));assertTrue(body.contains(ACTOR.toString()));
        for(String privateField:List.of("source_event_id","sourceEventId","recipientId","phone","proof","price","POD","SITE_READ"))assertFalse(body.contains(privateField));
        var first=mvc.perform(post(PATH+"/"+NOTICE+"/read").secure(true).header("Origin",ORIGIN)).andReturn().getResponse();assertEquals(200,first.getStatus());
        var replay=mvc.perform(post(PATH+"/"+NOTICE+"/read").secure(true).header("Origin",ORIGIN)).andReturn().getResponse();assertEquals(first.getContentAsString(),replay.getContentAsString());
        assertEquals("no-store",replay.getHeader("Cache-Control"));assertTrue(get(PATH+"/unread-count").getContentAsString().contains("\"unread\":\"0\""));
    }
}
