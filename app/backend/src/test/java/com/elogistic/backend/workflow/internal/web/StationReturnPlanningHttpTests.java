package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.workflow.internal.StationReturnPlanningWorkflow;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationReturnPlanningHttpTests {
    private final UUID site=UUID.randomUUID(),action=UUID.randomUUID(),shipment=UUID.randomUUID(),key=UUID.randomUUID(),parcel=UUID.randomUUID();
    private final StationReturnPlanningWorkflow workflow=mock(StationReturnPlanningWorkflow.class);
    private final StaffRequestContext sessions=mock(StaffRequestContext.class);
    private final StaffRequestContext.Request actor=new StaffRequestContext.Request(UUID.randomUUID(),"test-ops");
    private final StationReturnPlanningWorkflow.Selection selected=new StationReturnPlanningWorkflow.Selection(new Revision(action,2),shipment);
    private final MockEnvironment env=new MockEnvironment().withProperty("identity.security.origin","https://localhost")
            .withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
            .withProperty("shipping.pilot.return-handover-enabled","true");
    private final StationReturnPlanningHttp http=new StationReturnPlanningHttp(workflow,sessions,env);
    private final StationNetworkRoutes.Route route=new StationNetworkRoutes.Route(site,1,UUID.randomUUID(),"ORIGIN",2,UUID.randomUUID(),1,
            "TEST","STANDARD","A2","A1",Instant.EPOCH,null);
    private final StationSorting.RouteReference reference=new StationSorting.RouteReference(route.destinationSiteId(),route.linkId(),1,1,2);
    private String ref(){return "{\"destinationSiteId\":\""+route.destinationSiteId()+"\",\"linkId\":\""+route.linkId()+"\",\"linkVersion\":1,\"originSiteVersion\":1,\"destinationSiteVersion\":2}";}
    private String current(){return "{\"returnVersion\":2,\"shipmentId\":\""+shipment+"\",\"manifestId\":null,\"afterManifest\":null}";}
    private String sort(){return "{\"returnVersion\":2,\"shipmentId\":\""+shipment+"\",\"operation\":\"SORT\",\"input\":{\"parcelId\":\""+parcel+"\",\"handlingVersion\":1,\"route\":"+ref()+"},\"acknowledged\":true}";}
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(String operation,String body) {
        var r=post("/api/v1/ops/sites/"+site+"/returns/"+action+"/planning/"+operation).secure(true)
                .header("Origin","https://localhost").contentType("application/json").content(body);
        return operation.equals("current")?r:r.header("Idempotency-Key",key).header("If-Match","\"i0\"");
    }
    @Test void workspaceProjectsOnlySelectedRouteParcelAndPlanningMetadata()throws Exception {
        var fact=new StationSorting.Facts(parcel,shipment,1,"TEST","ORIGIN",route,null);
        var state=new StationSorting.LegState(null,false,true,0);
        var page=new StationManifest.Page(site,List.of(),0,null,true,true);
        when(sessions.current()).thenReturn(actor);
        when(workflow.current(actor,site,selected,null,null)).thenReturn(new StationReturnPlanningWorkflow.Workspace(
                selected,"FINAL",List.of(fact),List.of(state),page,null,null,null));
        var response=MockMvcBuilders.standaloneSetup(http).build().perform(request("current",current())).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
        assertEquals(Set.of("returnId","returnVersion","shipmentId","stationCode","route","parcels","manifests","nextAfter","canCreateManifest","manifest","trip","drivers"),json.propertyNames());
        assertEquals(parcel.toString(),json.path("parcels").get(0).path("parcelId").asString());
        for(String hidden:List.of("actorId","operationId","provenance","coverage","requestId",key.toString()))assertFalse(response.getContentAsString().contains(hidden));
        verify(workflow).current(actor,site,selected,null,null);verifyNoMoreInteractions(workflow);
    }
    @Test void commandAndReceiptBindOriginalContentButNeverDiscloseTheCommandKey()throws Exception {
        var decision=new StationSorting.Decision(UUID.randomUUID(),parcel,shipment,site,1,1,"TEST","ORIGIN",route,UUID.randomUUID(),Instant.EPOCH,null,"PRIVATE");
        var result=new StationSorting.Result(decision,new StationSorting.Receipt(key,decision.id(),1,"COMMITTED",false));
        var command=new StationSorting.Command(parcel,1,reference,0,"Approved Return to original DropOff");when(sessions.current()).thenReturn(actor);
        when(workflow.sort(actor,site,selected,key,command)).thenReturn(result);
        when(workflow.sortReceipt(actor,site,selected,key,command)).thenReturn(result);
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(String operation:List.of("command","receipt")) {
            var response=mvc.perform(request(operation,sort())).andReturn().getResponse();assertEquals(200,response.getStatus());
            assertTrue(response.getHeader("Cache-Control").contains("no-store"));
            var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
            assertEquals(Set.of("returnId","returnVersion","shipmentId","operation","targetId","targetVersion","state"),json.propertyNames());
            assertEquals(decision.id().toString(),json.path("targetId").asString());
            assertFalse(response.getContentAsString().contains(key.toString()));assertFalse(response.getContentAsString().contains("PRIVATE"));
        }
        verify(workflow).sort(actor,site,selected,key,command);verify(workflow).sortReceipt(actor,site,selected,key,command);verifyNoMoreInteractions(workflow);
    }
    @Test void rejectsExtraFactsInvalidTransportMissingAcknowledgementAndUnapprovedOperations()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(String body:List.of(sort().replace("true","false"),sort().replace("\"SORT\"","\"TRIP_REASSIGN\""),
                sort().replace("\"returnVersion\":2","\"returnVersion\":1"),sort().replace("\"input\":{","\"input\":{\"actorId\":\"x\","),
                sort().replace("\"handlingVersion\":1","\"handlingVersion\":9007199254740992"),
                sort().replace("\"returnVersion\":2","\"returnVersion\":2,\"returnVersion\":2")," ".repeat(65537)))
            assertEquals(400,mvc.perform(request("command",body)).andReturn().getResponse().getStatus());
        assertEquals(428,mvc.perform(request("current",sort()).with(r->{r.setRequestURI(r.getRequestURI().replace("/current","/command"));return r;})
                .header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(request("current",current()).secure(false)).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(request("current",current()).queryParam("actor","x")).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(request("current",current()).header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
        verifyNoInteractions(workflow);
    }
    @Test void manifestAndTripCommandsUseTheOriginalVersionAndRecoveryNeverDispatchesAWrite()throws Exception {
        UUID manifest=UUID.randomUUID(),decision=UUID.randomUUID(),seal=UUID.randomUUID(),driver=UUID.randomUUID();
        when(sessions.current()).thenReturn(actor);var now=Instant.EPOCH;
        var item=new StationManifest.Selection(parcel,decision,2,1);
        var cargo=List.of(new StationManifest.Item(parcel,shipment,decision,2,1));
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(boolean sealed:new boolean[]{false,true}) {
            String operation=sealed?"MANIFEST_SEAL":"MANIFEST_CREATE",domain=sealed?"SEAL":"CREATE";long expected=sealed?1:0;
            var command=new StationManifest.Command(sealed?manifest:null,expected,reference,List.of(item));
            var snapshot=new StationManifest.Snapshot(manifest,"AP-M-"+"a".repeat(32),site,expected+1,sealed?"SEALED":"DRAFT",route,cargo,
                    driver,now,driver,now,sealed?new StationManifest.Seal(seal,key,driver,now,2):null,"PRIVATE");
            var result=new StationManifest.Result(snapshot,new StationManifest.Receipt(key,manifest,operation,expected+1,"COMMITTED",false));
            when(workflow.manifest(actor,site,selected,key,domain,command)).thenReturn(result);
            when(workflow.manifestReceipt(actor,site,selected,key,domain,command)).thenReturn(result);
            String input="{\"manifestId\":"+(sealed?"\""+manifest+"\"":"null")+",\"route\":"+ref()+",\"items\":[{\"parcelId\":\""+parcel+"\",\"decisionId\":\""+decision+"\",\"decisionVersion\":2,\"handlingVersion\":1}]}";
            String body="{\"returnVersion\":2,\"shipmentId\":\""+shipment+"\",\"operation\":\""+operation+"\",\"input\":"+input+",\"acknowledged\":true}";
            for(String endpoint:List.of("command","receipt")) {
                var request=request(endpoint,body);request.with(r->{r.removeHeader("If-Match");r.addHeader("If-Match","\"i"+expected+"\"");return r;});
                var response=mvc.perform(request).andReturn().getResponse();assertEquals(200,response.getStatus());
                assertFalse(response.getContentAsString().contains(key.toString()));assertTrue(response.getContentAsString().contains(manifest.toString()));
            }
            verify(workflow).manifest(actor,site,selected,key,domain,command);verify(workflow).manifestReceipt(actor,site,selected,key,domain,command);
        }
        var command=new LinehaulPlanning.Command(null,0,manifest,2,seal,driver);
        var trip=new LinehaulPlanning.Trip(UUID.randomUUID(),"AP-T-"+"b".repeat(32),1,"ASSIGNED",manifest,2,
                new LinehaulPlanning.Seal(seal,2,now),route,new LinehaulPlanning.Assignment(UUID.randomUUID(),1,driver,"Test driver"),List.of(),now,now,"PRIVATE");
        var result=new LinehaulPlanning.Result(trip,new LinehaulPlanning.Receipt(key,trip.id(),"TRIP_CREATE",1,"COMMITTED",false));
        when(workflow.trip(actor,site,selected,key,command)).thenReturn(result);when(workflow.tripReceipt(actor,site,selected,key,command)).thenReturn(result);
        String body="{\"returnVersion\":2,\"shipmentId\":\""+shipment+"\",\"operation\":\"TRIP_CREATE\",\"input\":{\"manifestId\":\""+manifest+"\",\"manifestVersion\":2,\"sealId\":\""+seal+"\",\"driverId\":\""+driver+"\"},\"acknowledged\":true}";
        for(String endpoint:List.of("command","receipt"))assertEquals(200,mvc.perform(request(endpoint,body)).andReturn().getResponse().getStatus());
        verify(workflow).trip(actor,site,selected,key,command);verify(workflow).tripReceipt(actor,site,selected,key,command);verifyNoMoreInteractions(workflow);
    }
    @Test void defaultOffAndSourceErrorsDoNotBecomePermissionOrStateFallbacks()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();env.setProperty("shipping.pilot.return-handover-enabled","false");
        assertEquals(503,mvc.perform(request("current",current())).andReturn().getResponse().getStatus());verifyNoInteractions(workflow);
        env.setProperty("shipping.pilot.return-handover-enabled","true");when(sessions.current()).thenReturn(actor);
        when(workflow.current(actor,site,selected,null,null)).thenThrow(new IllegalStateException("PRIVATE_SOURCE"));
        var response=mvc.perform(request("current",current())).andReturn().getResponse();
        assertEquals(503,response.getStatus());assertEquals("{\"code\":\"RETURN_PLANNING_UNAVAILABLE\"}",response.getContentAsString());
        doThrow(new SecurityException("PRIVATE_AUTH")).when(workflow).current(actor,site,selected,null,null);
        assertEquals(404,mvc.perform(request("current",current())).andReturn().getResponse().getStatus());
    }
}
