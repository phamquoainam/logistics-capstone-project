package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.*;
import com.elogistic.backend.merchant.api.customer.BusinessWorkspaces;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.workflow.internal.CustomerLinehaulTracking;
import com.elogistic.backend.workflow.internal.CustomerDeliveryTracking;
import com.elogistic.backend.workflow.internal.ShipmentJourney;
import com.elogistic.backend.finance.api.ShipmentFreightReads;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** HTTP boundary fixtures only; genuine Identity/Dispatch acceptance is separate. */
class CustomerLinehaulTrackingHttpTests {
    static final String ORIGIN="https://localhost:19443";
    static final UUID OWNER=UUID.randomUUID(),ORG=UUID.randomUUID(),SHIPMENT=UUID.randomUUID(),PARCEL=UUID.randomUUID(),EVENT=UUID.randomUUID();
    static final String PERSONAL="/api/v1/customer/shipments/"+SHIPMENT+"/tracking";
    static final String BUSINESS="/api/v1/merchant-organizations/"+ORG+"/shipments/"+SHIPMENT+"/tracking";
    final class Admission implements CustomerAdmission {
        Context active;boolean revoked;
        public <T>T execute(String encoded,UUID request,Set<UUID> references,Function<Context,T> work){
            var subject=new Subject(OWNER,"Synthetic","synthetic@example.invalid",1,true);
            active=new Context(request,UUID.randomUUID(),subject,Map.of(OWNER,subject));
            try{requireCurrent(active);return work.apply(active);}finally{active=null;}
        }
        public void requireCurrent(Context context){if(revoked||context!=active)throw CustomerProfileHttp.problem(401,"SESSION_INVALID");}
        public void meaningfulAction(Context context){throw new AssertionError("READ_ONLY");}
    }
    final Admission admission=new Admission();final PilotHandling handling=mock(PilotHandling.class);
    final CustomerLinehaulTracking tracking=mock(CustomerLinehaulTracking.class);
    final CustomerDeliveryTracking delivery=mock(CustomerDeliveryTracking.class);
    final ShipmentJourney journey=mock(ShipmentJourney.class);
    final ShipmentFreightReads freight=mock(ShipmentFreightReads.class);
    boolean allowFreight=true;
    DefaultListableBeanFactory factory;MockMvc mvc;boolean denied;int resourceReads;
    @BeforeEach @SuppressWarnings("unchecked") void setup(){
        var workspaces=(BusinessWorkspaces)Proxy.newProxyInstance(BusinessWorkspaces.class.getClassLoader(),new Class<?>[]{BusinessWorkspaces.class},(p,m,args)->switch(m.getName()){
            case "references"->Set.of(OWNER);
            case "inOrganization"->{
                var access=(BusinessWorkspaces.Access)args[0];access.requireCurrent();
                if(!ORG.equals(args[1]))throw new BusinessWorkspaces.Failure("BUSINESS_CONTEXT_UNAVAILABLE");
                var scope=new BusinessWorkspaces.Scope(){
                    public BusinessWorkspaces.Context context(){requireCurrent();return new BusinessWorkspaces.Context(ORG,"Synthetic",UUID.randomUUID(),"OWNER",List.of("shipment.draft.read"),1);}
                    public void requireCurrent(){access.requireCurrent();}
                    public void requireInitialOwner(){requireCurrent();}
                    public boolean permits(String permission,UUID site){requireCurrent();return allowFreight || !"shipment.finance.read".equals(permission);}
                    public void requireActiveFacility(UUID site){requireCurrent();}
                    public Set<UUID> facilities(String permission){requireCurrent();return Set.of();}
                };
                yield ((Function<BusinessWorkspaces.Scope,?>)args[2]).apply(scope);
            }
            default->throw new AssertionError(m.getName());
        });
        when(handling.self(any(),any())).thenAnswer(i->{((ShippingDrafts.Access)i.getArgument(0)).requireCurrent();resource();return null;});
        when(handling.businessSelf(any(),any())).thenAnswer(i->{((BusinessPreparations.Access)i.getArgument(0)).requireCurrent();resource();return null;});
        var event=new CustomerLinehaulTracking.Milestone(EVENT,CustomerLinehaulTracking.Type.HANDOVER_CONFIRMED,Instant.parse("2026-12-04T01:00:00Z"),"ORIGIN-SITE",List.of(PARCEL));
        var page=new CustomerLinehaulTracking.Page(List.of(event),42L);
        when(tracking.personalAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        when(tracking.businessAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        when(tracking.personalLifecycleAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        when(tracking.businessLifecycleAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        factory=new DefaultListableBeanFactory();factory.registerSingleton("tracking",tracking);factory.registerSingleton("delivery",delivery);build(workspaces);
    }
    void resource(){resourceReads++;if(denied)throw new PilotHandlingFailure(PilotHandlingFailure.Code.RESOURCE_NOT_FOUND);}
    void build(BusinessWorkspaces workspaces){
        CustomerRequestContext requests=()->new CustomerRequestContext.Request(UUID.randomUUID(),"explicit-admission-fixture");
        var business=new BusinessPreparationHttp(admission,requests,workspaces,null,null);
        mvc=MockMvcBuilders.standaloneSetup(
                new CustomerAfterSalesHttp(admission,requests,business,handling,journey,freight,ORIGIN),
                new CustomerLinehaulTrackingHttp(admission,requests,business,handling,factory.getBeanProvider(CustomerLinehaulTracking.class),factory.getBeanProvider(CustomerDeliveryTracking.class),ORIGIN))
                .setControllerAdvice(new OnboardingHttpErrors()).build();
    }
    private void ownShipment(){
        var cargo=new PilotHandling.Handling(SHIPMENT,"BOOKED",1,
                List.of(new PilotHandling.ParcelState(PARCEL,1,"internal-barcode","BOOKED")),List.of(),true,true);
        doReturn(cargo).when(handling).self(any(),eq(SHIPMENT));
        doReturn(cargo).when(handling).businessSelf(any(),eq(SHIPMENT));
    }
    @Test void afterSalesExposesOnlyOwnedEventsAndScopedFreight() throws Exception {
        ownShipment();
        when(journey.afterSales(any(),eq(SHIPMENT),eq(List.of(PARCEL)))).thenReturn(
                List.of(new ShipmentJourney.Milestone(PARCEL,"HANDBACK",Instant.parse("2026-12-04T02:00:00Z"))));
        when(freight.status(any(),eq(SHIPMENT))).thenReturn("UNPAID");
        for(String path:List.of(PERSONAL,BUSINESS)) {
            var response=read(path.replace("/tracking","/after-sales"));
            assertEquals(200,response.getStatus());
            assertEquals("no-store",response.getHeader("Cache-Control"));
            var json=new tools.jackson.databind.ObjectMapper().readTree(response.getContentAsString());
            assertEquals(Set.of("shipmentId","events","freightStatus"),json.propertyNames());
            var event=json.get("events").get(0);
            assertEquals(Set.of("parcelId","status","occurredAt"),event.propertyNames());
            assertEquals("HANDBACK",event.get("status").asString());
            assertEquals("UNPAID",json.get("freightStatus").asString());
        }
        allowFreight=false;
        var restricted=read(BUSINESS.replace("/tracking","/after-sales"));
        assertEquals(200,restricted.getStatus());
        assertTrue(restricted.getContentAsString().contains("\"freightStatus\":null"));
        verify(freight,times(2)).status(any(),eq(SHIPMENT));
    }
    @Test void afterSalesDeniesBeforeReadingSourcesAndOnLateRevocation() throws Exception {
        denied=true;
        String personal=PERSONAL.replace("/tracking","/after-sales");
        assertEquals(400,read(personal+"?extra=1").getStatus());
        assertEquals(404,read(personal).getStatus());
        assertEquals(404,read(BUSINESS.replace("/tracking","/after-sales")).getStatus());
        verifyNoInteractions(journey,freight);
        denied=false;
        ownShipment();
        when(journey.afterSales(any(),any(),any())).thenThrow(new CustomerDeliveryTracking.Unavailable())
                .thenAnswer(i->{admission.revoked=true;return List.of();});
        assertEquals(503,read(personal).getStatus());
        assertEquals(401,read(personal).getStatus());
    }
    org.springframework.mock.web.MockHttpServletResponse read(String path)throws Exception{return mvc.perform(get(path).secure(true)).andReturn().getResponse();}
    @Test void personalAndBusinessProjectionUsesEventCursorAndNeverDisclosesGlobalPositionOrOperationalMetadata()throws Exception{
        for(String path:List.of(PERSONAL,BUSINESS)){
            var response=read(path+"?afterEvent="+EVENT+"&limit=1");assertEquals(200,response.getStatus());
            String body=response.getContentAsString();assertTrue(body.contains("\"nextEventId\":\""+EVENT+"\""));assertTrue(body.contains(PARCEL.toString()));
            for(String field:List.of("nextPosition","tripId","movementId","receiptId","actorId","barcode","price","DELIVERED","IN_TRANSIT"))assertFalse(body.contains(field));
            assertEquals("no-store",response.getHeader("Cache-Control"));assertEquals("no-referrer",response.getHeader("Referrer-Policy"));
        }
        assertEquals(4,resourceReads);verify(tracking).personalAfter(any(),eq(SHIPMENT),eq(EVENT),eq(1));verify(tracking).businessAfter(any(),eq(SHIPMENT),eq(EVENT),eq(1));
        for(String path:List.of(PERSONAL,BUSINESS)){
            var response=read(path+"?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2&afterEvent="+EVENT+"&limit=1");
            assertEquals(200,response.getStatus());assertTrue(response.getContentAsString().contains("\"schemaVersion\":\"PRIVATE_LINEHAUL_TRACKING_2\""));
            assertFalse(response.getContentAsString().contains("nextPosition"));
        }
        verify(tracking).personalLifecycleAfter(any(),eq(SHIPMENT),eq(EVENT),eq(1));
        verify(tracking).businessLifecycleAfter(any(),eq(SHIPMENT),eq(EVENT),eq(1));
    }
    @Test void owningResourceDenialPrecedesSourceAvailabilityAndCursorLookupAndRevocationCannotReturnStaleData()throws Exception{
        denied=true;assertEquals(404,read(PERSONAL+"?afterEvent="+EVENT).getStatus());assertEquals(404,read(BUSINESS).getStatus());verifyNoInteractions(tracking);
        assertEquals(404,read(PERSONAL+"?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2").getStatus());verifyNoInteractions(tracking);
        factory.destroySingleton("tracking");assertEquals(404,read(PERSONAL).getStatus());denied=false;assertEquals(503,read(PERSONAL).getStatus());
        admission.revoked=true;assertEquals(401,read(PERSONAL).getStatus());
    }
    @Test void queryIdentifiersBodyAndOriginAreClosedBeforeAnySourceRead()throws Exception{
        for(String query:List.of("?actorId="+OWNER,"?after=42","?limit=0","?limit=51","?limit=01","?limit=1&limit=2","?afterEvent=bad","?afterEvent=00000000-0000-0000-0000-000000000000"))assertEquals(400,read(PERSONAL+query).getStatus());
        for(String query:List.of("?schemaVersion=UNKNOWN","?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2&schemaVersion=PRIVATE_LINEHAUL_TRACKING_1"))assertEquals(400,read(PERSONAL+query).getStatus());
        assertEquals(400,mvc.perform(get(PERSONAL).secure(true).content("{}")).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(get(PERSONAL)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(get(PERSONAL).secure(true).header("Origin","https://foreign.invalid")).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(get(PERSONAL).secure(true).header("Origin",ORIGIN,ORIGIN)).andReturn().getResponse().getStatus());
        assertEquals(0,resourceReads);verifyNoInteractions(tracking);
    }
    @Test void sourceFailuresStayUnavailableAndInvalidCursorNeverTurnsIntoAnEmptySuccessfulTimeline()throws Exception{
        when(tracking.personalAfter(any(),any(),any(),anyInt())).thenThrow(new CustomerLinehaulTracking.Unavailable());
        var response=read(PERSONAL);assertEquals(503,response.getStatus());assertEquals("{\"code\":\"TRACKING_SOURCE_UNAVAILABLE\"}",response.getContentAsString());
        when(tracking.personalLifecycleAfter(any(),any(),any(),anyInt())).thenThrow(new CustomerLinehaulTracking.Unavailable());
        assertEquals(503,read(PERSONAL+"?schemaVersion=PRIVATE_LINEHAUL_TRACKING_2").getStatus());
        doThrow(new CustomerLinehaulTracking.InvalidCursor()).when(tracking).personalAfter(any(),any(),any(),anyInt());assertEquals(400,read(PERSONAL+"?afterEvent="+EVENT).getStatus());
        doAnswer(i->{admission.revoked=true;return new CustomerLinehaulTracking.Page(List.of(),null);}).when(tracking).personalAfter(any(),any(),any(),anyInt());assertEquals(401,read(PERSONAL).getStatus());
    }

    @Test void deliveryProjectionUsesCurrentPersonalAndBusinessScopeAndClosedMetadataAllowlist()throws Exception{
        var at=Instant.parse("2026-12-06T01:00:00Z");
        var page=new CustomerDeliveryTracking.Page(List.of(new CustomerDeliveryTracking.Milestone(EVENT,"DELIVERED",at,List.of(PARCEL))),null,new CustomerDeliveryTracking.Completion(true,EVENT,at));
        when(delivery.personalAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        when(delivery.businessAfter(any(),eq(SHIPMENT),any(),anyInt())).thenReturn(page);
        for(String path:List.of(PERSONAL,BUSINESS)){
            var response=read(path+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1&limit=1");assertEquals(200,response.getStatus());
            var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
            assertEquals(Set.of("schemaVersion","shipmentId","events","nextEventId","completion"),json.propertyNames());
            assertEquals(Set.of("id","type","occurredAt","parcelIds"),json.get("events").get(0).propertyNames());
            assertEquals(Set.of("complete","anchorEventId","occurredAt"),json.get("completion").propertyNames());
            assertEquals("DELIVERED",json.get("events").get(0).get("type").asString());assertTrue(json.get("completion").get("complete").asBoolean());
            for(String field:List.of("siteCode","nextPosition","assignmentId","courierId","releaseMovementId","attemptId","podId","serverObjectId","sha256","price"))assertFalse(response.getContentAsString().contains(field));
            assertEquals("no-store",response.getHeader("Cache-Control"));assertEquals("no-referrer",response.getHeader("Referrer-Policy"));
        }
        verify(delivery).personalAfter(any(),eq(SHIPMENT),isNull(),eq(1));verify(delivery).businessAfter(any(),eq(SHIPMENT),isNull(),eq(1));verifyNoInteractions(tracking);
    }
    @Test void deliveryProjectionChecksOwningDenialBeforeProviderAndRejectsLateRevocation()throws Exception{
        denied=true;factory.destroySingleton("delivery");
        for(String path:List.of(PERSONAL,BUSINESS))assertEquals(404,read(path+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1&afterEvent="+EVENT).getStatus());
        verifyNoInteractions(delivery,tracking);denied=false;factory.registerSingleton("delivery",delivery);
        when(delivery.personalAfter(any(),any(),any(),anyInt())).thenAnswer(i->{admission.revoked=true;return new CustomerDeliveryTracking.Page(List.of(),null,new CustomerDeliveryTracking.Completion(false,null,null));});
        var response=read(PERSONAL+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1");assertEquals(401,response.getStatus());assertFalse(response.getContentAsString().contains(SHIPMENT.toString()));
    }
    @Test void deliveryProjectionKeepsMissingSourceAndForeignCursorDistinctFromAnEmptyTimeline()throws Exception{
        factory.destroySingleton("delivery");assertEquals(503,read(PERSONAL+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1").getStatus());factory.registerSingleton("delivery",delivery);
        when(delivery.personalAfter(any(),any(),any(),anyInt())).thenThrow(new CustomerDeliveryTracking.Unavailable());
        var response=read(PERSONAL+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1");assertEquals(503,response.getStatus());assertEquals("{\"code\":\"TRACKING_SOURCE_UNAVAILABLE\"}",response.getContentAsString());
        doThrow(new CustomerDeliveryTracking.InvalidCursor()).when(delivery).personalAfter(any(),any(),any(),anyInt());
        assertEquals(400,read(PERSONAL+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1&afterEvent="+EVENT).getStatus());verifyNoInteractions(tracking);
    }
    @Test void partialDeliveryProjectionNeverClaimsWholeShipmentCompletion()throws Exception{
        var page=new CustomerDeliveryTracking.Page(List.of(new CustomerDeliveryTracking.Milestone(EVENT,"DELIVERED",Instant.parse("2026-12-06T01:00:00Z"),List.of(PARCEL))),null,new CustomerDeliveryTracking.Completion(false,null,null));
        when(delivery.personalAfter(any(),any(),any(),anyInt())).thenReturn(page);
        var response=read(PERSONAL+"?schemaVersion=PRIVATE_DELIVERY_TRACKING_1");assertEquals(200,response.getStatus());
        var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());assertFalse(json.get("completion").get("complete").asBoolean());assertTrue(json.get("completion").get("anchorEventId").isNull());assertTrue(json.get("completion").get("occurredAt").isNull());assertEquals(1,json.get("events").size());
    }

    @Test void legacyCustomerContextWithoutCompletionProviderStillStartsWithoutDatabaseSideEffects(){
        var source=mock(javax.sql.DataSource.class);
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()){
            context.getEnvironment().setActiveProfiles("customer","identity");
            context.registerBean(javax.sql.DataSource.class,()->source);
            context.registerBean(PilotHandling.class,()->handling);
            context.registerBean(com.elogistic.backend.dispatch.api.LinehaulOccurrences.class,()->mock(com.elogistic.backend.dispatch.api.LinehaulOccurrences.class));
            context.register(com.elogistic.backend.workflow.internal.CustomerLinehaulTrackingConfiguration.class,com.elogistic.backend.workflow.internal.CustomerDeliveryTrackingConfiguration.class);context.refresh();
            assertEquals(1,context.getBeansOfType(CustomerLinehaulTracking.class).size());assertEquals(1,context.getBeansOfType(CustomerDeliveryTracking.class).size());
            assertTrue(context.getBeansOfType(CompletedDeliveryOccurrences.class).isEmpty());verifyNoInteractions(source,handling);
        }
    }
}
