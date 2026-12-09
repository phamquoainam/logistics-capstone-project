package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.*;
import com.elogistic.backend.workflow.internal.LinehaulReceivingWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Closed-wire units. Mock admissions and results are never real native/receiving proof. */
class LinehaulReceivingHttpTests {
    private final UUID site=UUID.randomUUID(),trip=UUID.randomUUID(),key=UUID.randomUUID(),scan=UUID.randomUUID();
    private final LinehaulReceivingWorkflow flow=mock(LinehaulReceivingWorkflow.class);
    private final OperationalStaffAdmission.Context oc=new OperationalStaffAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new OperationalStaffAdmission.Subject(UUID.randomUUID(),"Synthetic Ops",3));
    private final CourierAdmission.Context cc=new CourierAdmission.Context(UUID.randomUUID(),UUID.randomUUID(),new CourierAdmission.Subject(UUID.randomUUID(),"Synthetic Driver",4));
    private final OperationalStaffAdmission ops=new OperationalStaffAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("ops-test",token);assertEquals(oc.requestId(),request);return work.apply(oc);}};
    private final CourierAdmission courier=new CourierAdmission(){public <T>T execute(String token,UUID request,Function<Context,T> work){assertEquals("courier-test",token);assertEquals(cc.requestId(),request);return work.apply(cc);}};
    private LinehaulReceivingHttp http(){return new LinehaulReceivingHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),flow);}
    private MockHttpServletRequest request(String json){var r=new MockHttpServletRequest();r.setMethod("POST");r.setContentType("application/json");r.setContent(json.getBytes(StandardCharsets.UTF_8));r.addHeader("Idempotency-Key",key.toString());r.addHeader("If-Match","\"i2\"");return r;}
    private LinehaulPlanning.Trip value(){var now=Instant.now();return new LinehaulPlanning.Trip(trip,"AP-T-"+trip.toString().replace("-",""),3,"ARRIVED",UUID.randomUUID(),1,
        new LinehaulPlanning.Seal(UUID.randomUUID(),1,now),new StationNetworkRoutes.Route(UUID.randomUUID(),1,site,"HUB-A2",1,UUID.randomUUID(),1,"D1","ROAD_STANDARD","A1","A2",now.minusSeconds(60),null),
        new LinehaulPlanning.Assignment(UUID.randomUUID(),1,cc.actor().accountId(),"Synthetic Driver"),List.of(),now,now,"LOCAL_TEST");}
    private LinehaulTransport.Result transport(boolean replayed){return new LinehaulTransport.Result(new LinehaulTransport.Workspace("LINEHAUL_TRANSPORT_1",value(),UUID.randomUUID(),null,null,List.of(),false,false),new LinehaulPlanning.Receipt(key,trip,"TRANSPORT_DEPART",3,"COMMITTED",replayed));}
    private LinehaulReceiving.Result receiving(boolean replayed){return new LinehaulReceiving.Result(new LinehaulReceiving.Workspace("LINEHAUL_RECEIVING_1",site,value(),null,List.of(),
        new LinehaulReceiving.Reconciliation(false,List.of(),List.of(),List.of(),List.of(),List.of(),List.of()),List.of(),List.of(),false),new LinehaulPlanning.Receipt(key,trip,"RECEIVING_CONFIRM",3,"COMMITTED",replayed));}
    @Test void readsRejectAuthorityDuplicateFiltersAndBodies(){
        for(String field:List.of("actorId","driverId","holder","state","scope","shipmentId")){var r=new MockHttpServletRequest();r.addParameter(field,"x");status(400,()->http().incoming(site.toString(),r));}
        for(String limit:List.of("0","51","01","-1")){var r=new MockHttpServletRequest();r.addParameter("limit",limit);status(400,()->http().incoming(site.toString(),r));}
        var duplicate=new MockHttpServletRequest();duplicate.addParameter("limit","1","2");status(400,()->http().incoming(site.toString(),duplicate));
        var body=new MockHttpServletRequest();body.setContent("{}".getBytes(StandardCharsets.UTF_8));status(400,()->http().transport(trip.toString(),body));
        status(400,()->http().receiving("00000000-0000-0000-0000-000000000000",trip.toString(),new MockHttpServletRequest()));verifyNoInteractions(flow);
    }
    @Test void transportRequiresEmptyBodyOriginalKeyAndCurrentVersion(){
        var missing=request("{}");missing.removeHeader("If-Match");status(428,()->http().depart(trip.toString(),missing));
        var noKey=request("{}");noKey.removeHeader("Idempotency-Key");status(400,()->http().depart(trip.toString(),noKey));
        for(String version:List.of("\"i0\"","\"i9007199254740991\"","*","W/\"i2\"")){var r=request("{}");r.removeHeader("If-Match");r.addHeader("If-Match",version);status(400,()->http().arrive(trip.toString(),r));}
        for(String json:List.of("{\"actorId\":null}","{\"state\":\"ARRIVED\"}","{\"occurredAt\":\"now\"}","[]","{} {}"))status(400,()->http().depart(trip.toString(),request(json)));
        verifyNoInteractions(flow);
    }
    @Test void transportCommandsBindNativeDriverKeyVersionAndRecovery(){
        var input=new LinehaulTransport.Command(trip,2);when(flow.transportCommand(cc,key,LinehaulTransport.Operation.DEPART,input)).thenReturn(transport(false));
        var fresh=assertDoesNotThrow(()->http().depart(trip.toString(),request("{}")));assertEquals(201,fresh.getStatusCode().value());assertEquals("\"i3\"",fresh.getHeaders().getETag());
        when(flow.transportCommand(cc,key,LinehaulTransport.Operation.ARRIVE,input)).thenReturn(transport(true));assertEquals(200,assertDoesNotThrow(()->http().arrive(trip.toString(),request("{}"))).getStatusCode().value());
        when(flow.transportRecover(cc,key)).thenReturn(transport(true));assertTrue(http().transportRecovery(key.toString(),new MockHttpServletRequest()).receipt().replayed());
        verify(flow).transportCommand(cc,key,LinehaulTransport.Operation.DEPART,input);verify(flow).transportCommand(cc,key,LinehaulTransport.Operation.ARRIVE,input);verify(flow).transportRecover(cc,key);
    }
    @Test void receivingReferencesAreClosedDistinctBoundedAndCannotChooseAcceptedSet(){
        for(String json:List.of("{\"scanIds\":[]}","{\"scanIds\":[\""+scan+"\",\""+scan+"\"]}","{\"scanIds\":[1]}","{\"scanIds\":[\""+scan+"\"],\"acceptedParcelIds\":[]}"))status(400,()->http().confirm(site.toString(),trip.toString(),request(json)));
        status(400,()->http().reconcile(site.toString(),trip.toString(),request("{\"scanIds\":[]}")));
        String tooMany="["+String.join(",",java.util.stream.IntStream.range(0,202).mapToObj(i->"\""+UUID.randomUUID()+"\"").toList())+"]";
        status(400,()->http().confirm(site.toString(),trip.toString(),request("{\"scanIds\":"+tooMany+"}")));
        for(String json:List.of("{\"kind\":\"SEAL\",\"value\":\"bad\"}","{\"kind\":\"PARCEL\",\"value\":\" \"}","{\"kind\":\"PARCEL\",\"value\":\"x\",\"actorId\":null}","{\"kind\":\"PARCEL\",\"kind\":\"PARCEL\",\"value\":\"x\"}"))status(400,()->http().scan(site.toString(),trip.toString(),request(json)));
        verifyNoInteractions(flow);
    }
    @Test void receivingCommandsAndRecoveryBindOriginalDestinationOpsContext(){
        var input=new LinehaulReceiving.Command(trip,2,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,scan.toString()),null,null);
        when(flow.receivingCommand(oc,site,key,LinehaulReceiving.Operation.SCAN,input)).thenReturn(receiving(false));
        assertEquals(201,assertDoesNotThrow(()->http().scan(site.toString(),trip.toString(),request("{\"kind\":\"SEAL\",\"value\":\""+scan+"\"}"))).getStatusCode().value());
        var confirm=new LinehaulReceiving.Command(trip,2,null,List.of(scan),null);when(flow.receivingCommand(oc,site,key,LinehaulReceiving.Operation.CONFIRM,confirm)).thenReturn(receiving(true));
        assertEquals(200,assertDoesNotThrow(()->http().confirm(site.toString(),trip.toString(),request("{\"scanIds\":[\""+scan+"\"]}"))).getStatusCode().value());
        when(flow.receivingRecover(oc,site,key)).thenReturn(receiving(true));assertTrue(http().receivingRecovery(site.toString(),key.toString(),new MockHttpServletRequest()).receipt().replayed());
        when(flow.incoming(oc,site,null,25)).thenReturn(new LinehaulReceiving.Page(site,List.of(),0,null));assertEquals(site,http().incoming(site.toString(),new MockHttpServletRequest()).siteId());
        verify(flow).receivingCommand(oc,site,key,LinehaulReceiving.Operation.SCAN,input);verify(flow).receivingCommand(oc,site,key,LinehaulReceiving.Operation.CONFIRM,confirm);
    }
    @Test void ownerAndDeferredFailuresStayFiniteAndUnavailableIsNotEmpty(){
        for(var code:LinehaulPlanning.Code.values()){
            doThrow(new LinehaulPlanning.Failure(code)).when(flow).transportDetail(cc,trip);int expected=switch(code){case VALIDATION_FAILED->400;case SESSION_INVALID->401;case AUTHORITY_REQUIRED->403;case RESOURCE_NOT_FOUND->404;case PRECONDITION_STALE->412;case TRANSFER_UNAVAILABLE->503;default->409;};
            status(expected,()->http().transport(trip.toString(),new MockHttpServletRequest()));
        }
        doThrow(new org.springframework.dao.DataIntegrityViolationException("private",new java.sql.SQLException("ERROR: AUTHORITY_REQUIRED\nprivate details","42501"))).when(flow).receivingDetail(oc,site,trip);
        status(403,()->http().receiving(site.toString(),trip.toString(),new MockHttpServletRequest()));
        doThrow(new IllegalStateException("private")).when(flow).incoming(oc,site,null,25);status(503,()->http().incoming(site.toString(),new MockHttpServletRequest()));
    }
    private MockHttpServletRequest routedRequest(String json){var r=request(json);r.addParameter("view","ROUTING_2");return r;}
    private MockHttpServletRequest routedRead(){var r=new MockHttpServletRequest();r.addParameter("view","ROUTING_2");return r;}
    private LinehaulTransport.RoutedResult routedTransport(boolean replayed){var w=transport(replayed).workspace();return new LinehaulTransport.RoutedResult(new LinehaulTransport.RoutedWorkspace("LINEHAUL_TRANSPORT_ROUTING_2",w.trip(),w.handoverId(),w.departure(),w.arrival(),w.courierHeldParcelIds(),w.canDepart(),w.canArrive(),null,null,null),transport(replayed).receipt());}
    @Test void routedTransportBindsNativeContextCapturedRouteOriginalKeyIfMatchAndReplay(){
        UUID revision=UUID.randomUUID();var command=new LinehaulTransport.RoutedCommand(trip,2,new LinehaulHandover.RouteReference(1,revision));
        when(flow.transportRoutedCommand(cc,key,LinehaulTransport.Operation.DEPART,command)).thenReturn(routedTransport(false));
        String body="{\"routing\":{\"routeVersion\":1,\"routeRevisionId\":\""+revision+"\"}}";
        var departure=assertDoesNotThrow(()->http().routedDepart(trip.toString(),routedRequest(body)));assertEquals(201,departure.getStatusCode().value());assertEquals("\"i3\"",departure.getHeaders().getETag());
        when(flow.transportRoutedCommand(cc,key,LinehaulTransport.Operation.ARRIVE,command)).thenReturn(routedTransport(true));assertEquals(200,assertDoesNotThrow(()->http().routedArrive(trip.toString(),routedRequest(body))).getStatusCode().value());
        when(flow.transportRoutedRecover(cc,key)).thenReturn(routedTransport(true));assertTrue(http().transportRoutedRecovery(key.toString(),routedRead()).receipt().replayed());
        verify(flow).transportRoutedCommand(cc,key,LinehaulTransport.Operation.DEPART,command);verify(flow).transportRoutedCommand(cc,key,LinehaulTransport.Operation.ARRIVE,command);verify(flow,never()).transportCommand(any(),any(),any(),any());
    }
    @Test void routedTransportRejectsMissingAmbiguousCoercedOverflowAndClientAuthorityBeforeFlow(){
        for(String json:List.of("{}","{\"routing\":null}","{\"routing\":{\"routeVersion\":\"1\",\"routeRevisionId\":null}}", "{\"routing\":{\"routeVersion\":1.0,\"routeRevisionId\":null}}",
            "{\"routing\":{\"routeVersion\":9007199254740992,\"routeRevisionId\":null}}", "{\"routing\":{\"routeVersion\":-1,\"routeRevisionId\":null}}", "{\"routing\":{\"routeVersion\":1,\"routeRevisionId\":null}}",
            "{\"routing\":{\"routeVersion\":0,\"routeRevisionId\":\""+trip+"\"}}", "{\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null,\"holderId\":null}}",
            "{\"routing\":{\"routeVersion\":0,\"routeVersion\":1,\"routeRevisionId\":null}}", "{\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null},\"expectedVersion\":2}", "{\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null},\"actorId\":null}"))status(400,()->http().routedDepart(trip.toString(),routedRequest(json)));
        String valid="{\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null}}";
        var duplicate=routedRequest(valid);duplicate.addParameter("view","ROUTING_2");status(400,()->http().routedDepart(trip.toString(),duplicate));
        status(400,()->http().routedDepart(trip.toString(),request(valid)));var unknown=routedRequest(valid);unknown.addParameter("scope","all");status(400,()->http().routedArrive(trip.toString(),unknown));
        status(400,()->http().depart(trip.toString(),routedRequest(valid)));verifyNoInteractions(flow);
    }
    @Test void routedTransportSelectorsUseActualSpringMappingsWithoutPlanningOrLegacyFallback()throws Exception{
        when(flow.transportRoutedDetail(cc,trip)).thenReturn(routedTransport(false).workspace());var planning=mock(com.elogistic.backend.workflow.internal.LinehaulPlanningWorkflow.class);
        var planningHttp=new LinehaulPlanningHttp(ops,()->new StaffRequestContext.Request(oc.requestId(),"ops-test"),courier,()->new StaffRequestContext.Request(cc.requestId(),"courier-test"),planning,flow);
        when(flow.transportRoutedList(cc,null,25)).thenReturn(new LinehaulPlanning.RoutedPage("LINEHAUL_TRANSPORT_PAGE_ROUTING_2",List.of(),0,null));
        when(planning.courierRoutedList(cc,null,25)).thenReturn(new LinehaulPlanning.RoutedPage("LINEHAUL_TRIP_PAGE_ROUTING_2",List.of(),0,null));
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(http(),planningHttp).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/trips/"+trip+"/transport").param("view","ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_TRANSPORT_ROUTING_2"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/trips").param("view","TRANSPORT_ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_TRANSPORT_PAGE_ROUTING_2"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/courier/trips").param("view","ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_TRIP_PAGE_ROUTING_2"));
        verify(flow).transportRoutedDetail(cc,trip);verify(flow).transportRoutedList(cc,null,25);verify(flow,never()).transportDetail(any(),any());verify(planning).courierRoutedList(cc,null,25);
    }

    private LinehaulReceiving.RoutedResult routedReceiving(boolean replayed){var w=receiving(replayed).workspace();return new LinehaulReceiving.RoutedResult(new LinehaulReceiving.RoutedWorkspace("LINEHAUL_RECEIVING_ROUTING_2",w.destinationSiteId(),w.trip(),w.arrival(),w.scans(),w.reconciliation(),w.receivingReceipts(),w.destinationHeldParcelIds(),w.canConfirm(),null,null),receiving(replayed).receipt());}
    @Test void routedReceivingKeepsOriginalKeyVersionAndExplicitCapturedProof(){
        UUID revision=UUID.randomUUID();var proof=new LinehaulHandover.RouteReference(1,revision);
        var input=new LinehaulReceiving.RoutedCommand(trip,2,new LinehaulReceiving.Scan(LinehaulReceiving.ScanKind.SEAL,scan.toString()),null,null,proof);
        when(flow.receivingRoutedCommand(oc,site,key,LinehaulReceiving.Operation.SCAN,input)).thenReturn(routedReceiving(false));
        String routing="\"routing\":{\"routeVersion\":1,\"routeRevisionId\":\""+revision+"\"}";
        var result=assertDoesNotThrow(()->http().routedScan(site.toString(),trip.toString(),routedRequest("{\"kind\":\"SEAL\",\"value\":\""+scan+"\","+routing+"}")));
        assertEquals(201,result.getStatusCode().value());assertEquals("\"i3\"",result.getHeaders().getETag());
        var confirm=new LinehaulReceiving.RoutedCommand(trip,2,null,List.of(scan),null,proof);when(flow.receivingRoutedCommand(oc,site,key,LinehaulReceiving.Operation.CONFIRM,confirm)).thenReturn(routedReceiving(true));
        assertEquals(200,assertDoesNotThrow(()->http().routedConfirm(site.toString(),trip.toString(),routedRequest("{\"scanIds\":[\""+scan+"\"],"+routing+"}"))).getStatusCode().value());
        when(flow.receivingRoutedRecover(oc,site,key)).thenReturn(routedReceiving(true));assertTrue(http().receivingRoutedRecovery(site.toString(),key.toString(),routedRead()).receipt().replayed());
        verify(flow).receivingRoutedCommand(oc,site,key,LinehaulReceiving.Operation.SCAN,input);verify(flow).receivingRoutedCommand(oc,site,key,LinehaulReceiving.Operation.CONFIRM,confirm);verify(flow,never()).receivingCommand(any(),any(),any(),any(),any());
    }
    @Test void routedReceivingDeniesMissingDuplicateForeignAndCoercedProofBeforeFlow(){
        String valid="{\"scanIds\":[\""+scan+"\"],\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null}}";
        for(String bad:List.of(valid.replace(",\"routing\":{\"routeVersion\":0,\"routeRevisionId\":null}",""),valid.replace("\"routeVersion\":0","\"routeVersion\":\"0\""),valid.replace("\"routeVersion\":0","\"routeVersion\":0.0"),valid.replace("\"routeVersion\":0","\"routeVersion\":9007199254740992"),valid.replace("\"routeVersion\":0","\"routeVersion\":1"),valid.replace("\"routeVersion\":0","\"routeVersion\":0,\"routeVersion\":0"),valid.replace("{\"scanIds\":","{\"actorId\":null,\"scanIds\":")))status(400,()->http().routedConfirm(site.toString(),trip.toString(),routedRequest(bad)));
        var duplicate=routedRequest(valid);duplicate.addParameter("view","ROUTING_2");status(400,()->http().routedConfirm(site.toString(),trip.toString(),duplicate));
        status(400,()->http().routedConfirm(site.toString(),trip.toString(),request(valid)));status(400,()->http().confirm(site.toString(),trip.toString(),routedRequest(valid)));
        var missing=routedRequest(valid);missing.removeHeader("If-Match");status(428,()->http().routedConfirm(site.toString(),trip.toString(),missing));verifyNoInteractions(flow);
    }
    @Test void routedReceivingSpringSelectorsPreserveLegacyAndCurrentSiteSourceSeparation()throws Exception{
        when(flow.incomingRouted(oc,site,null,25)).thenReturn(new LinehaulReceiving.RoutedPage("LINEHAUL_RECEIVING_PAGE_ROUTING_2",site,List.of(),0,null));
        when(flow.receivingRoutedDetail(oc,site,trip)).thenReturn(routedReceiving(false).workspace());var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(http()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/ops/sites/"+site+"/incoming-trips").param("view","ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_RECEIVING_PAGE_ROUTING_2"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/ops/sites/"+site+"/transfers/"+trip+"/receiving").param("view","ROUTING_2")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.schemaVersion").value("LINEHAUL_RECEIVING_ROUTING_2"));
        verify(flow).incomingRouted(oc,site,null,25);verify(flow).receivingRoutedDetail(oc,site,trip);verify(flow,never()).incoming(any(),any(),any(),anyInt());verify(flow,never()).receivingDetail(any(),any(),any());
    }
    @FunctionalInterface private interface Work{void run()throws Exception;}
    private static void status(int expected,Work work){assertEquals(expected,assertThrows(CustomerProfileHttp.HttpProblem.class,work::run).status);}
}
