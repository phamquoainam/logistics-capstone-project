package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulPlanningWorkflow;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed transport contract only. Real issued sessions/grants/transactions are tested in PG/runtime. */
class LinehaulPlanningHttpTests {
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),manifest=UUID.randomUUID(),seal=UUID.randomUUID(),driver=UUID.randomUUID(),key=UUID.randomUUID();
    private final LinehaulPlanningWorkflow flow=mock(LinehaulPlanningWorkflow.class);
    private final LinehaulReceivingWorkflow transport=mock(LinehaulReceivingWorkflow.class);
    private final OperationalStaffAdmission.Context opsContext=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic OPS",3));
    private final CourierAdmission.Context driverContext=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(driver,"Synthetic Driver",4));
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("ops-http-test",token);assertEquals(opsContext.requestId(),request);return work.apply(opsContext);}};
    private final CourierAdmission courier=new CourierAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("courier-http-test",token);assertEquals(driverContext.requestId(),request);return work.apply(driverContext);}};
    private LinehaulPlanningHttp http(){return new LinehaulPlanningHttp(ops,()->new StaffRequestContext.Request(opsContext.requestId(),"ops-http-test"),courier,()->new StaffRequestContext.Request(driverContext.requestId(),"courier-http-test"),flow,transport);}
    private String body(){return "{\"manifestId\":\""+manifest+"\",\"manifestVersion\":3,\"sealId\":\""+seal+"\",\"driverId\":\""+driver+"\"}";}
    private MockHttpServletRequest request(String json,long version){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(json.getBytes(StandardCharsets.UTF_8));r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"i"+version+"\"");return r;}
    private LinehaulPlanning.Result result(boolean replayed){var stamp=Instant.now();var route=new StationNetworkRoutes.Route(site,1,UUID.randomUUID(),"HUB-A2",1,UUID.randomUUID(),1,"D1","ROAD_STANDARD","A1","A2",stamp.minusSeconds(60),null);
        var snapshot=new LinehaulPlanning.Trip(trip,"AP-T-"+trip.toString().replace("-",""),1,"ASSIGNED",manifest,3,new LinehaulPlanning.Seal(seal,3,stamp),route,new LinehaulPlanning.Assignment(UUID.randomUUID(),1,driver,"Synthetic Driver"),List.of(),stamp,stamp,"LOCAL_TEST");
        return new LinehaulPlanning.Result(snapshot,new LinehaulPlanning.Receipt(key,trip,"TRIP_CREATE",1,"COMMITTED",replayed));}
    @Test void unknownDuplicatePaginationAndBodyQueriesNeverReachOwner(){
        for(String field:List.of("actorId","scope","permission","state","custody")){var r=new MockHttpServletRequest();r.addParameter(field,"x");status(400,()->http().list(site.toString(),r));}
        for(String value:List.of("0","51","01","-1","99999999999999999999")){var r=new MockHttpServletRequest();r.addParameter("limit",value);status(400,()->http().assigned(r));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");status(400,()->http().list(site.toString(),duplicate));
        var body=new MockHttpServletRequest();body.setContent("{}".getBytes(StandardCharsets.UTF_8));status(400,()->http().assigned(body));verifyNoInteractions(flow);
        for(String value:List.of("","transport_1","HANDOVER","CURRENT")){var view=new MockHttpServletRequest();view.addParameter("view",value);status(400,()->http().assigned(view));}
        var views=new MockHttpServletRequest();views.addParameter("view","TRANSPORT_1","TRANSPORT_1");status(400,()->http().assigned(views));verifyNoInteractions(transport);
        status(400,()->http().list(site.toString(),views));
        var wrong=new MockHttpServletRequest();wrong.addParameter("view","TRANSPORT_1");status(400,()->http().list(site.toString(),wrong));
    }
    @Test void originalKeyAndConditionalHeaderAreMandatory(){var absent=request(body(),0);absent.removeHeader("Idempotency-Key");status(400,()->http().create(site.toString(),absent));
        var missing=request(body(),0);missing.removeHeader("If-Match");status(428,()->http().create(site.toString(),missing));
        status(400,()->http().create(site.toString(),request(body(),1)));status(400,()->http().reassign(site.toString(),trip.toString(),request("{\"driverId\":\""+driver+"\"}",0)));verifyNoInteractions(flow);
    }
    @Test void createRejectsClientFactsDuplicatesAndUnsafeVersions(){
        for(String field:List.of("actorId","route","coverage","items","holder","expectedVersion")){var b=body().replace("}",",\""+field+"\":null}");status(400,()->http().create(site.toString(),request(b,0)));}
        var duplicate=body().replace("}",",\"driverId\":\""+driver+"\"}");status(400,()->http().create(site.toString(),request(duplicate,0)));
        status(400,()->http().create(site.toString(),request(body().replace("\"manifestVersion\":3","\"manifestVersion\":9007199254740992"),0)));
        status(400,()->http().create(site.toString(),request(" ".repeat(65537),0)));verifyNoInteractions(flow);
    }
    @Test void exactCreateUsesOpsContextOriginalKeyAndReplayStatus(){var command=new LinehaulPlanning.Command(null,0,manifest,3,seal,driver);var first=result(false);when(flow.command(opsContext,site,key,"CREATE",command)).thenReturn(first);
        var response=assertDoesNotThrow(()->http().create(site.toString(),request(body(),0)));assertEquals(201,response.getStatusCode().value());assertEquals("\"i1\"",response.getHeaders().getETag());assertSame(first,response.getBody());
        when(flow.command(opsContext,site,key,"CREATE",command)).thenReturn(result(true));assertEquals(200,assertDoesNotThrow(()->http().create(site.toString(),request(body(),0))).getStatusCode().value());
    }
    @Test void reassignmentBindsPathAndExpectedVersion(){var command=new LinehaulPlanning.Command(trip,4,null,0,null,driver);when(flow.command(opsContext,site,key,"REASSIGN",command)).thenReturn(result(false));
        assertDoesNotThrow(()->http().reassign(site.toString(),trip.toString(),request("{\"driverId\":\""+driver+"\"}",4)));verify(flow).command(opsContext,site,key,"REASSIGN",command);
    }
    @Test void courierUsesNativeContextAndRejectsCallerDriverSelection(){var r=new MockHttpServletRequest();r.addParameter("driverId",UUID.randomUUID().toString());status(400,()->http().assigned(r));
        when(flow.courierList(driverContext,null,25)).thenReturn(new LinehaulPlanning.CourierPage(List.of(),0,null));assertEquals(0,http().assigned(new MockHttpServletRequest()).total());verify(flow).courierList(driverContext,null,25);verify(flow,never()).list(any(),any(),any(),any(),any(),anyInt());
        verifyNoInteractions(transport);var view=new MockHttpServletRequest();view.addParameter("view","TRANSPORT_1");view.addParameter("after",trip.toString());view.addParameter("limit","10");
        var expected=new LinehaulPlanning.CourierPage(List.of(),0,null);when(transport.transportList(driverContext,trip,10)).thenReturn(expected);
        assertSame(expected,http().assigned(view));verify(transport).transportList(driverContext,trip,10);
        var current=new MockHttpServletRequest();current.addParameter("view","LIFECYCLE_2");current.addParameter("after",trip.toString());current.addParameter("limit","10");
        var opsPage=new LinehaulPlanning.Page(site,List.of(),0,null,false);when(flow.list(opsContext,site,null,null,trip,10)).thenReturn(opsPage);
        assertSame(opsPage,http().list(site.toString(),current));verify(flow).list(opsContext,site,null,null,trip,10);
        status(400,()->http().detail(site.toString(),trip.toString(),current));
    }
    @Test void recoveryKeepsOriginalKeyAndUnavailableNeverBecomesEmpty(){when(flow.recover(opsContext,site,key)).thenThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.RESOURCE_NOT_FOUND));status(404,()->http().recover(site.toString(),key.toString(),new MockHttpServletRequest()));verify(flow).recover(opsContext,site,key);
        when(flow.courierList(driverContext,null,25)).thenThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE));status(503,()->http().assigned(new MockHttpServletRequest()));
        var view=new MockHttpServletRequest();view.addParameter("view","TRANSPORT_1");when(transport.transportList(driverContext,null,25)).thenThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE));status(503,()->http().assigned(view));
        var legacy=new LinehaulPlanningHttp(ops,()->new StaffRequestContext.Request(opsContext.requestId(),"ops-http-test"),courier,()->new StaffRequestContext.Request(driverContext.requestId(),"courier-http-test"),flow);status(503,()->legacy.assigned(view));}
    @Test void finiteOwnerErrorsAndDeferredSqlFailuresRemainSafe(){for(var code:LinehaulPlanning.Code.values()){
        doThrow(new LinehaulPlanning.Failure(code)).when(flow).detail(opsContext,site,trip);int expected=switch(code){case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case TRANSFER_UNAVAILABLE->503;default->409;};status(expected,()->http().detail(site.toString(),trip.toString(),new MockHttpServletRequest()));}
        doThrow(new org.springframework.dao.DataIntegrityViolationException("scoped",new java.sql.SQLException("ERROR: AUTHORITY_REQUIRED\nprivate detail","42501"))).when(flow).detail(opsContext,site,trip);status(403,()->http().detail(site.toString(),trip.toString(),new MockHttpServletRequest()));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("scoped",new java.sql.SQLException("ERROR: private AUTHORITY_REQUIRED text","23514"))).when(flow).detail(opsContext,site,trip);status(503,()->http().detail(site.toString(),trip.toString(),new MockHttpServletRequest()));
    }
    @Test void routingViewUsesActualSpringSelectionAndKeepsNativeEtag()throws Exception{
        var page=new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(),0,null);
        when(flow.courierRoutedList(driverContext,null,25)).thenReturn(page);
        var snapshot=new LinehaulPlanning.RoutedTrip("LINEHAUL_TRIP_ROUTING_2",result(false).trip(),null);
        when(flow.courierRoutedDetail(driverContext,trip)).thenReturn(snapshot);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(http()).build();
        var list=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/trips").param("view","ROUTING_2")).andReturn();
        assertEquals(200,list.getResponse().getStatus());assertTrue(list.getResponse().getContentAsString().contains("LINEHAUL_TRIP_PAGE_ROUTING_2"));
        var detail=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/trips/"+trip).param("view","ROUTING_2")).andReturn();
        assertEquals(200,detail.getResponse().getStatus());assertEquals("\"i1\"",detail.getResponse().getHeader("ETag"));assertTrue(detail.getResponse().getContentAsString().contains("LINEHAUL_TRIP_ROUTING_2"));
        verify(flow).courierRoutedList(driverContext,null,25);verify(flow).courierRoutedDetail(driverContext,trip);verify(flow,never()).courierList(any(),any(),anyInt());verifyNoInteractions(transport);
    }
    @Test void routingViewRejectsDuplicateForeignAndUnavailableInputs(){
        for(String invalid:List.of("","TRANSPORT_1","routing_2")){
            var request=new MockHttpServletRequest();request.addParameter("view",invalid);status(400,()->http().assignedRouting(request));status(400,()->http().assignedRoutingDetail(trip.toString(),request));
        }
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("view","ROUTING_2","ROUTING_2");status(400,()->http().assignedRouting(duplicate));status(400,()->http().assignedRoutingDetail(trip.toString(),duplicate));
        var foreign=new MockHttpServletRequest();foreign.addParameter("view","ROUTING_2");foreign.addParameter("driverId",driver.toString());status(400,()->http().assignedRouting(foreign));verifyNoInteractions(flow);
        var request=new MockHttpServletRequest();request.addParameter("view","ROUTING_2");
        when(flow.courierRoutedList(driverContext,null,25)).thenThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE));status(503,()->http().assignedRouting(request));
        when(flow.courierRoutedDetail(driverContext,trip)).thenThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.AUTHORITY_REQUIRED));status(403,()->http().assignedRoutingDetail(trip.toString(),request));verifyNoInteractions(transport);
    }
    @FunctionalInterface private interface Work{void run()throws Exception;}
    private static void status(int expected,Work work){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
}
