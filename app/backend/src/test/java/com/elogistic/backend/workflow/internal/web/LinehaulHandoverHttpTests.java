package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulHandoverWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed ingress units, not native Mobile or physical acceptance evidence. */
class LinehaulHandoverHttpTests {
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),key=UUID.randomUUID();
    private final LinehaulHandoverWorkflow flow=mock(LinehaulHandoverWorkflow.class);
    private final OperationalStaffAdmission.Context oc=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",3));
    private final CourierAdmission.Context cc=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Courier",4));
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("ops-test",token);assertEquals(oc.requestId(),request);return work.apply(oc);}};
    private final CourierAdmission courier=new CourierAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("courier-test",token);assertEquals(cc.requestId(),request);return work.apply(cc);}};
    private LinehaulHandoverHttp http(){return new LinehaulHandoverHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),flow);}
    private MockHttpServletRequest request(String json){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(json.getBytes(StandardCharsets.UTF_8));r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"i2\"");return r;}
    private LinehaulHandover.Result result(boolean replayed){var now=Instant.now();var route=new StationNetworkRoutes.Route(site,1,UUID.randomUUID(),"HUB-A2",1,UUID.randomUUID(),1,"D1","ROAD_STANDARD","A1","A2",now.minusSeconds(60),null);
        var value=new LinehaulPlanning.Trip(trip,"AP-T-"+trip.toString().replace("-",""),2,"ASSIGNED",UUID.randomUUID(),3,new LinehaulPlanning.Seal(UUID.randomUUID(),3,now),route,new LinehaulPlanning.Assignment(UUID.randomUUID(),2,cc.actor().accountId(),"Synthetic Driver"),List.of(),now,now,"LOCAL_TEST");
        return new LinehaulHandover.Result(new LinehaulHandover.Workspace(value,new LinehaulHandover.ScanProgress(false,List.of()),true,null,false),new LinehaulPlanning.Receipt(key,trip,"HANDOVER_COURIER_CONFIRM",2,"COMMITTED",replayed));}
    private MockHttpServletRequest routedRequest(String body){var r=request(body);r.addParameter("view","ROUTING_2");return r;}
    private MockHttpServletRequest routedRead(){var r=new MockHttpServletRequest();r.addParameter("view","ROUTING_2");return r;}
    private LinehaulHandover.RoutedResult routedResult(boolean replayed){
        var original=result(replayed);var w=original.workspace();var t=w.trip();
        var route=new LinehaulEffectiveRoute("LINEHAUL_EFFECTIVE_ROUTE_2",t.id(),t.version(),t.assignment().id(),t.assignment().version(),t.manifestId(),t.manifestVersion(),t.seal().id(),LinehaulEffectiveRoute.RouteKind.ORIGINAL,0,null,t.route().destinationSiteId(),t.route(),LinehaulEffectiveRoute.ContinuationStatus.NOT_CAPTURED,List.of());
        return new LinehaulHandover.RoutedResult(new LinehaulHandover.RoutedWorkspace("LINEHAUL_HANDOVER_ROUTING_2",t,w.scans(),w.driverConfirmed(),w.handover(),w.canHandover(),route),original.receipt());
    }
    @Test void readsRejectClientAuthorityDuplicateFiltersAndBodies(){
        for(String field:List.of("driverId","actorId","siteId","holder","state","scope")){var r=new MockHttpServletRequest();r.addParameter(field,"x");status(400,()->http().assigned(r));}
        var r=new MockHttpServletRequest();r.addParameter("limit","1","2");status(400,()->http().list(site.toString(),r));
        for(String invalid:List.of("0","51","01","-1")){var q=new MockHttpServletRequest();q.addParameter("limit",invalid);status(400,()->http().assigned(q));}
        var body=new MockHttpServletRequest();body.setContent("{}".getBytes(StandardCharsets.UTF_8));status(400,()->http().assignedDetail(trip.toString(),body));verifyNoInteractions(flow);
    }
    @Test void originalKeyCurrentVersionAndExactScanAreMandatory(){
        var missing=request("{}");missing.removeHeader("If-Match");status(428,()->http().opsConfirm(site.toString(),trip.toString(),missing));
        var noKey=request("{}");noKey.removeHeader("Idempotency-Key");status(400,()->http().opsConfirm(site.toString(),trip.toString(),noKey));
        for(String version:List.of("\"i0\"","\"i9007199254740991\"","*","W/\"i2\"")){var q=request("{}");q.removeHeader("If-Match");q.addHeader("If-Match",version);status(400,()->http().opsConfirm(site.toString(),trip.toString(),q));}
        for(String json:List.of("{\"kind\":\"PARCEL\",\"value\":\"fake\"}","{\"kind\":\"SEAL\",\"value\":\"not-a-uuid\"}","{\"kind\":\"GPS\",\"value\":\"x\"}","{\"kind\":\"SEAL\",\"value\":\""+trip+"\",\"actorId\":null}","{\"kind\":\"SEAL\",\"kind\":\"SEAL\",\"value\":\""+trip+"\"}"))status(400,()->http().courierScan(trip.toString(),request(json)));
        for(String reference:List.of("null","{}","{\"routeVersion\":1,\"routeRevisionId\":null}","{\"routeVersion\":0,\"routeRevisionId\":\""+trip+"\"}","{\"routeVersion\":18446744073709551616,\"routeRevisionId\":null}","{\"routeVersion\":1.0,\"routeRevisionId\":null}","{\"routeVersion\":\"0\",\"routeRevisionId\":null}","{\"routeVersion\":0,\"routeRevisionId\":null,\"actorId\":null}")){
            var q=routedRequest("{\"vehicleChecked\":true,\"loadChecked\":true,\"routing\":"+reference+"}");status(400,()->http().courierRoutedConfirm(trip.toString(),q));
        }
        var duplicate=routedRequest("{}");duplicate.addParameter("view","ROUTING_2");status(400,()->http().opsRoutedConfirm(site.toString(),trip.toString(),duplicate));
        verifyNoInteractions(flow);
    }
    @Test void onlyDriverLiteralChecklistCanReachNativeConfirmation(){
        for(String json:List.of("{}","{\"vehicleChecked\":false,\"loadChecked\":true}","{\"vehicleChecked\":\"true\",\"loadChecked\":true}","{\"vehicleChecked\":true,\"loadChecked\":true,\"actorId\":null}"))status(400,()->http().courierConfirm(trip.toString(),request(json)));
        status(400,()->http().opsConfirm(site.toString(),trip.toString(),request("{\"vehicleChecked\":true,\"loadChecked\":true}")));
        var command=new LinehaulHandover.Command(trip,2,null,new LinehaulHandover.Checklist(true,true));when(flow.courierCommand(cc,key,LinehaulHandover.Operation.CONFIRM,command)).thenReturn(result(false));
        var response=assertDoesNotThrow(()->http().courierConfirm(trip.toString(),request("{\"vehicleChecked\":true,\"loadChecked\":true}")));assertEquals(201,response.getStatusCode().value());assertEquals("\"i2\"",response.getHeaders().getETag());verify(flow).courierCommand(cc,key,LinehaulHandover.Operation.CONFIRM,command);verify(flow,never()).command(any(),any(),any(),any(),any());
        var routedCommand=new LinehaulHandover.RoutedCommand(trip,2,null,new LinehaulHandover.Checklist(true,true),new LinehaulHandover.RouteReference(0,null));
        when(flow.courierRoutedCommand(cc,key,LinehaulHandover.Operation.CONFIRM,routedCommand)).thenReturn(routedResult(false));
        var routed=assertDoesNotThrow(()->http().courierRoutedConfirm(trip.toString(),routedRequest("{\"vehicleChecked\":true,\"loadChecked\":true,\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null}}")));
        assertEquals(201,routed.getStatusCode().value());assertEquals("\"i2\"",routed.getHeaders().getETag());verify(flow).courierRoutedCommand(cc,key,LinehaulHandover.Operation.CONFIRM,routedCommand);
    }
    @Test void opsConfirmationAndScansBindNativeContextPathKeyAndReplay(){
        var command=new LinehaulHandover.Command(trip,2,null,null);when(flow.command(oc,site,key,LinehaulHandover.Operation.CONFIRM,command)).thenReturn(result(true));
        assertEquals(200,assertDoesNotThrow(()->http().opsConfirm(site.toString(),trip.toString(),request("{}"))).getStatusCode().value());verify(flow).command(oc,site,key,LinehaulHandover.Operation.CONFIRM,command);
        var scan=new LinehaulHandover.Command(trip,2,new LinehaulHandover.Scan(LinehaulHandover.ScanKind.SEAL,trip.toString()),null);when(flow.command(oc,site,key,LinehaulHandover.Operation.SCAN,scan)).thenReturn(result(false));
        assertDoesNotThrow(()->http().opsScan(site.toString(),trip.toString(),request("{\"kind\":\"SEAL\",\"value\":\""+trip+"\"}")));verify(flow).command(oc,site,key,LinehaulHandover.Operation.SCAN,scan);
        UUID revision=UUID.randomUUID();var routed=new LinehaulHandover.RoutedCommand(trip,2,null,null,new LinehaulHandover.RouteReference(1,revision));
        when(flow.routedCommand(oc,site,key,LinehaulHandover.Operation.CONFIRM,routed)).thenReturn(routedResult(true));
        assertEquals(200,assertDoesNotThrow(()->http().opsRoutedConfirm(site.toString(),trip.toString(),routedRequest("{\"routing\":{\"routeVersion\":1,\"routeRevisionId\":\""+revision+"\"}}"))).getStatusCode().value());verify(flow).routedCommand(oc,site,key,LinehaulHandover.Operation.CONFIRM,routed);
    }
    @Test void ownOriginalKeyRecoveryAndNativeListsPreserveScope(){
        when(flow.courierRecover(cc,key)).thenReturn(result(true));assertTrue(http().courierRecover(key.toString(),new MockHttpServletRequest()).receipt().replayed());verify(flow).courierRecover(cc,key);
        when(flow.recover(oc,site,key)).thenReturn(result(true));http().recover(site.toString(),key.toString(),new MockHttpServletRequest());verify(flow).recover(oc,site,key);
        when(flow.courierList(cc,null,25)).thenReturn(new LinehaulPlanning.CourierPage(List.of(),0,null));assertEquals(0,http().assigned(new MockHttpServletRequest()).total());verify(flow).courierList(cc,null,25);
        var current=new MockHttpServletRequest();current.addParameter("view","LIFECYCLE_2");
        when(flow.detailLifecycle(oc,site,trip)).thenReturn(result(false).workspace());
        assertEquals("\"i2\"",http().detail(site.toString(),trip.toString(),current).getHeaders().getETag());verify(flow).detailLifecycle(oc,site,trip);
        when(flow.detail(oc,site,trip)).thenReturn(result(false).workspace());http().detail(site.toString(),trip.toString(),new MockHttpServletRequest());verify(flow).detail(oc,site,trip);
        status(400,()->http().assignedDetail(trip.toString(),current));status(400,()->http().recover(site.toString(),key.toString(),current));
        for(String view:List.of("LIFECYCLE_1","TRANSPORT_1","","lifecycle_2")){var invalid=new MockHttpServletRequest();invalid.addParameter("view",view);status(400,()->http().detail(site.toString(),trip.toString(),invalid));status(400,()->http().list(site.toString(),invalid));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("view","LIFECYCLE_2","LIFECYCLE_2");status(400,()->http().detail(site.toString(),trip.toString(),duplicate));
        doThrow(new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE)).when(flow).detailLifecycle(oc,site,trip);status(503,()->http().detail(site.toString(),trip.toString(),current));
        when(flow.courierRoutedList(cc,null,25)).thenReturn(new LinehaulHandover.RoutedPage("LINEHAUL_HANDOVER_PAGE_ROUTING_2",null,List.of(),0,null,false));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(http()).build();
        assertDoesNotThrow(()->mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/handovers").param("view","ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_HANDOVER_PAGE_ROUTING_2")));
        verify(flow).courierRoutedList(cc,null,25);
        when(flow.courierRoutedRecover(cc,key)).thenReturn(routedResult(true));assertTrue(http().courierRoutedRecover(key.toString(),routedRead()).receipt().replayed());verify(flow).courierRoutedRecover(cc,key);
    }
    @Test void ownerAndDeferredFailuresStayFiniteAndUnavailableIsNotEmpty(){
        for(var code:LinehaulPlanning.Code.values()){doThrow(new LinehaulPlanning.Failure(code)).when(flow).courierDetail(cc,trip);int expected=switch(code){case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case TRANSFER_UNAVAILABLE->503;default->409;};status(expected,()->http().assignedDetail(trip.toString(),new MockHttpServletRequest()));}
        doThrow(new org.springframework.dao.DataIntegrityViolationException("private",new java.sql.SQLException("ERROR: AUTHORITY_REQUIRED\nprivate details","42501"))).when(flow).courierDetail(cc,trip);status(403,()->http().assignedDetail(trip.toString(),new MockHttpServletRequest()));
        doThrow(new IllegalStateException("private")).when(flow).courierList(cc,null,25);status(503,()->http().assigned(new MockHttpServletRequest()));
        doThrow(new StationInventory.Failure(StationInventory.Code.AUTHORITY_REQUIRED)).when(flow).courierRoutedDetail(cc,trip);status(403,()->http().courierRoutedDetail(trip.toString(),routedRead()));
        doThrow(new StationSorting.Failure(StationSorting.Code.SORTING_UNAVAILABLE)).when(flow).courierRoutedDetail(cc,trip);status(503,()->http().courierRoutedDetail(trip.toString(),routedRead()));
    }
    @FunctionalInterface private interface Work{void run()throws Exception;}
    private static void status(int expected,Work action){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,action::run).status);}
}
