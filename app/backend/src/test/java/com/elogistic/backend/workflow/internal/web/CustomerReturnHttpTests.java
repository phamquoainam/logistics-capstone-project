package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.customer.CustomerRequestContext;
import com.elogistic.backend.orders.api.CustomerReturnRequests;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.workflow.internal.CustomerReturnWorkflow;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class CustomerReturnHttpTests {
    private final CustomerReturnWorkflow workflow=mock(CustomerReturnWorkflow.class);
    private final CustomerRequestContext sessions=mock(CustomerRequestContext.class);
    private final UUID shipment=UUID.randomUUID(),parcel=UUID.randomUUID(),key=UUID.randomUUID();
    private final String base="/api/v1/customer/shipments/"+shipment+"/actions";
    private final CustomerRequestContext.Request session=new CustomerRequestContext.Request(UUID.randomUUID(),"issued");
    private final MockEnvironment env=new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
            .withProperty("customer.rollout","SANDBOX").withProperty("shipping.pilot.customer-return-enabled","true")
            .withProperty("identity.security.origin","https://localhost");
    private final CustomerReturnHttp http=new CustomerReturnHttp(workflow,sessions,env);

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder input(String operation,String body) {
        return post(base+operation).secure(true).header("Origin","https://localhost")
                .header("Idempotency-Key",key).contentType("application/json").content(body);
    }
    private String body() {return "{\"kind\":\"RETURN\",\"parcelIds\":[\""+parcel+"\"]}";}

    @Test void requestUsesExistingWorkflowAndOnlyDisclosesApprovedReceiptMetadata()throws Exception {
        when(sessions.current()).thenReturn(session);
        var saved=new CustomerReturnRequests.Receipt(new Revision(UUID.randomUUID(),1),UUID.randomUUID(),Instant.EPOCH);
        var command=new CustomerReturnRequests.Command(shipment,List.of(parcel),key);
        when(workflow.request(session,null,null,command)).thenReturn(saved);
        var response=MockMvcBuilders.standaloneSetup(http).build().perform(input("/request",body())).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
        assertEquals(Set.of("shipmentId","parcelIds","requestId","requestVersion","receiptId","recordedAt"),json.propertyNames());
        assertEquals(saved.request().id().toString(),json.get("requestId").asString());
        verify(workflow).request(session,null,null,command);verifyNoMoreInteractions(workflow);
    }

    @Test void receiptMissDoesNotCreateOrApproveAReturn()throws Exception {
        when(sessions.current()).thenReturn(session);
        var command=new CustomerReturnRequests.Command(shipment,List.of(parcel),key);
        when(workflow.receipt(session,null,null,command)).thenReturn(Optional.empty());
        var response=MockMvcBuilders.standaloneSetup(http).build().perform(input("/receipt",body())).andReturn().getResponse();
        assertEquals(204,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        verify(workflow).receipt(session,null,null,command);verify(workflow,never()).request(any(),any(),any(),any());
    }

    @Test void historyRestoresOnlyTheSubmittedReceiptWithoutOriginalKeyOrMutation()throws Exception {
        when(sessions.current()).thenReturn(session);
        var receipt=new CustomerReturnRequests.Receipt(new Revision(UUID.randomUUID(),1),UUID.randomUUID(),Instant.EPOCH);
        when(workflow.history(session,null,null,shipment)).thenReturn(Optional.of(new CustomerReturnRequests.Submitted(receipt,List.of(parcel))));
        var response=MockMvcBuilders.standaloneSetup(http).build().perform(
                post(base+"/history").secure(true).header("Origin","https://localhost")
                        .contentType("application/json").content("{\"kind\":\"RETURN\"}")).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        assertFalse(response.getContentAsString().contains(key.toString()));
        verify(workflow).history(session,null,null,shipment);verifyNoMoreInteractions(workflow);
    }

    @Test void previewUsesOwningSourcesWithoutAKeyAndOnlyReturnsTheVerifiedParcelSet()throws Exception {
        when(sessions.current()).thenReturn(session);
        var selection=new CustomerReturnRequests.Selection(shipment,List.of(parcel));
        when(workflow.preview(session,null,null,selection)).thenReturn(selection);
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        var request=post(base+"/preview").secure(true).header("Origin","https://localhost")
                .contentType("application/json").content(body());
        var response=mvc.perform(request).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
        assertEquals(Set.of("shipmentId","parcelIds","state"),json.propertyNames());
        assertEquals("CAN_REQUEST",json.get("state").asString());
        verify(workflow).preview(session,null,null,selection);verifyNoMoreInteractions(workflow);
        when(workflow.preview(session,null,null,selection)).thenReturn(new CustomerReturnRequests.Selection(shipment,List.of(UUID.randomUUID())));
        assertEquals(503,mvc.perform(request).andReturn().getResponse().getStatus());
    }

    @Test void duplicateUnknownAndAuthorityFieldsAreRejectedBeforeProviderUse()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(var body:List.of(body().replace("\"kind\":\"RETURN\"","\"kind\":\"RETURN\",\"kind\":\"RETURN\""),
                body().replace("\"RETURN\"","\"CANCEL\""),body().replace("}",",\"actorId\":\""+key+"\"}"),
                body().replace("]",",\""+parcel+"\"]"),"{\"kind\":\"RETURN\",\"parcelIds\":[]}",
                body()+"{}",body().replace("}",",\"organizationId\":\""+key+"\"}"))) {
            assertEquals(400,mvc.perform(input("/request",body)).andReturn().getResponse().getStatus());
        }
        assertEquals(400,mvc.perform(input("/request",body()).header("Idempotency-Key",UUID.randomUUID())).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(input("/request?actor=x",body())).andReturn().getResponse().getStatus());
        verifyNoInteractions(workflow,sessions);
    }

    @Test void tlsOriginSizeAndLiveFlagRemainRequired()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        assertEquals(403,mvc.perform(input("/request",body()).secure(false)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(input("/request",body()).header("Origin","https://foreign.invalid")).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(input("/request"," ".repeat(16385))).andReturn().getResponse().getStatus());
        env.setProperty("shipping.pilot.customer-return-enabled","false");
        assertEquals(503,mvc.perform(input("/request",body())).andReturn().getResponse().getStatus());
        verifyNoInteractions(workflow,sessions);
    }

    @Test void businessContextIsAnExactPairAndNeverSuppliesActorAuthority()throws Exception {
        var org=UUID.randomUUID();var facility=UUID.randomUUID();when(sessions.current()).thenReturn(session);
        var json=body().replace("}",",\"organizationId\":\""+org+"\",\"facilityId\":\""+facility+"\"}");
        var command=new CustomerReturnRequests.Command(shipment,List.of(parcel),key);
        when(workflow.receipt(session,org,facility,command)).thenReturn(Optional.empty());
        assertEquals(204,MockMvcBuilders.standaloneSetup(http).build().perform(input("/receipt",json)).andReturn().getResponse().getStatus());
        verify(workflow).receipt(session,org,facility,command);
    }

    @Test void sourceErrorsAndWrongOwnershipDoNotLeakPrivateMessages()throws Exception {
        when(sessions.current()).thenReturn(session);
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(var failure:List.of(new IllegalStateException("PRIVATE_SOURCE_DETAIL"),new SecurityException("PRIVATE_ACCOUNT"),
                new IllegalStateException("RETURN_KEY_CONFLICT"))) {
            doThrow(failure).when(workflow).request(any(),any(),any(),any());
            var response=mvc.perform(input("/request",body())).andReturn().getResponse();
            assertEquals(failure instanceof SecurityException?404:failure.getMessage().equals("RETURN_KEY_CONFLICT")?409:503,response.getStatus());
            assertFalse(response.getContentAsString().contains("PRIVATE"));
            assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        }
    }

    private final com.elogistic.backend.workflow.internal.ReturnHandoverWorkflow physical=mock(com.elogistic.backend.workflow.internal.ReturnHandoverWorkflow.class);
    private final com.elogistic.backend.identity.api.staff.StaffRequestContext stationSessions=mock(com.elogistic.backend.identity.api.staff.StaffRequestContext.class);
    private final com.elogistic.backend.identity.api.staff.StaffRequestContext.Request stationSession=
            new com.elogistic.backend.identity.api.staff.StaffRequestContext.Request(UUID.randomUUID(),"operations-issued");
    private final com.elogistic.backend.dispatch.api.ReturnHandovers.Selection returned=
            new com.elogistic.backend.dispatch.api.ReturnHandovers.Selection(UUID.randomUUID(),2,shipment,UUID.randomUUID(),1,List.of(parcel));
    private final UUID confirmation=UUID.randomUUID(),handoverReceipt=UUID.randomUUID();
    private String physicalPath(boolean station,String operation) {
        return (station?"/api/v1/ops/sites/"+returned.station():"/api/v1/customer")+"/returns/"+returned.action()+"/"+operation;
    }
    private Map<String,Object> physicalBody(boolean station,boolean current) {
        var body=new HashMap<String,Object>();body.put("returnVersion",2);body.put("shipmentId",shipment);
        body.put("stationVersion",1);body.put("parcelIds",List.of(parcel));
        if(!station)body.put("stationId",returned.station());
        if(!current){body.put("sourceDigest","a".repeat(64));body.put("acknowledged",true);if(station)body.put("confirmationId",confirmation);}
        return body;
    }
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder physicalInput(boolean station,String operation,Object body)throws Exception {
        return post(physicalPath(station,operation)).secure(true).header("Origin","https://localhost")
                .contentType("application/json").content(body instanceof String raw?raw:tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(body));
    }
    private ReturnHandoverHttp physicalHttp() {
        env.setProperty("shipping.pilot.return-handover-enabled","true");
        when(sessions.current()).thenReturn(session);when(stationSessions.current()).thenReturn(stationSession);
        return new ReturnHandoverHttp(physical,sessions,stationSessions,env);
    }
    @Test void twoPartyReturnHttpOnlyReturnsBoundMetadataAndUsesSeparateSessions()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(physicalHttp()).build();
        var current=new com.elogistic.backend.dispatch.api.ReturnHandovers.Current(returned,"a".repeat(64),null,null,
                com.elogistic.backend.dispatch.api.ReturnHandovers.Stage.AVAILABLE,true,false);
        when(physical.recipientCurrent(session,returned)).thenReturn(current);
        when(physical.recipientCurrent(session,returned.action(),shipment)).thenReturn(current);
        var discovered=mvc.perform(physicalInput(false,"current",Map.of("shipmentId",shipment))).andReturn().getResponse();
        assertEquals(200,discovered.getStatus());
        verify(physical).recipientCurrent(session,returned.action(),shipment);
        var response=mvc.perform(physicalInput(false,"current",physicalBody(false,true))).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
        assertEquals(Set.of("returnId","returnVersion","shipmentId","stationId","stationVersion","parcelIds","sourceDigest",
                "confirmationId","handoverReceiptId","stage","canConfirmRecipient","canCompleteHandover"),json.propertyNames());
        var recipientCommand=new com.elogistic.backend.dispatch.api.ReturnHandovers.Command(key,returned,"a".repeat(64),true,null);
        var recipient=new com.elogistic.backend.dispatch.api.ReturnHandovers.Receipt(returned,confirmation,Instant.EPOCH,null,null,
                com.elogistic.backend.dispatch.api.ReturnHandovers.Stage.RECIPIENT_CONFIRMED);
        when(physical.confirmRecipient(session,recipientCommand)).thenReturn(recipient);
        response=mvc.perform(physicalInput(false,"confirm",physicalBody(false,false)).header("Idempotency-Key",key)).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertFalse(response.getContentAsString().contains(key.toString()));
        var stationCommand=new com.elogistic.backend.dispatch.api.ReturnHandovers.Command(key,returned,"a".repeat(64),true,confirmation);
        var completed=new com.elogistic.backend.dispatch.api.ReturnHandovers.Receipt(returned,confirmation,Instant.EPOCH,handoverReceipt,
                Instant.EPOCH.plusSeconds(1),com.elogistic.backend.dispatch.api.ReturnHandovers.Stage.RETURNED);
        when(physical.completeHandover(stationSession,stationCommand)).thenReturn(completed);
        response=mvc.perform(physicalInput(true,"complete",physicalBody(true,false)).header("Idempotency-Key",key)).andReturn().getResponse();
        assertEquals(200,response.getStatus());
        json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
        assertEquals(Set.of("returnId","returnVersion","shipmentId","stationId","stationVersion","parcelIds",
                "confirmationId","confirmedAt","handoverReceiptId","handedOverAt","stage"),json.propertyNames());
        assertEquals("RETURNED",json.get("stage").asString());assertEquals(handoverReceipt.toString(),json.get("handoverReceiptId").asString());
        verify(physical).recipientCurrent(session,returned);verify(physical).confirmRecipient(session,recipientCommand);
        verify(physical).completeHandover(stationSession,stationCommand);verifyNoMoreInteractions(physical);
    }
    @Test void physicalReturnHttpReceiptMissNeverWritesAndConflictsAreRedacted()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(physicalHttp()).build();
        when(physical.recipientReceipt(any(),any())).thenReturn(Optional.empty());
        when(physical.handoverReceipt(any(),any())).thenReturn(Optional.empty());
        for(boolean station:List.of(false,true)) {
            var response=mvc.perform(physicalInput(station,"receipt",physicalBody(station,false)).header("Idempotency-Key",key)).andReturn().getResponse();
            assertEquals(204,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
        }
        verify(physical,never()).confirmRecipient(any(),any());verify(physical,never()).completeHandover(any(),any());
        doThrow(new org.springframework.jdbc.UncategorizedSQLException("private query","private SQL",
                new java.sql.SQLException("ERROR: RETURN_COMMAND_BINDING_CONFLICT\nPRIVATE KEY","23514")))
                .when(physical).completeHandover(any(),any());
        var response=mvc.perform(physicalInput(true,"complete",physicalBody(true,false)).header("Idempotency-Key",key)).andReturn().getResponse();
        assertEquals(409,response.getStatus());assertEquals("{\"code\":\"IDEMPOTENCY_CONFLICT\"}",response.getContentAsString());
    }
    @Test void physicalReturnHttpRejectsExtraAuthorityMalformedBodiesAndTransport()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(physicalHttp()).build();clearInvocations(sessions,stationSessions);
        for(boolean station:List.of(false,true)) {
            for(String field:List.of("actorId","recipientId","organizationId","facilityId","mandateId","permission")) {
                var body=physicalBody(station,false);body.put(field,key);
                assertEquals(400,mvc.perform(physicalInput(station,station?"complete":"confirm",body).header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
            }
            var body=physicalBody(station,false);body.put("parcelIds",List.of(parcel,parcel));
            assertEquals(400,mvc.perform(physicalInput(station,"receipt",body).header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
            body=physicalBody(station,false);body.put("acknowledged",false);
            assertEquals(400,mvc.perform(physicalInput(station,"receipt",body).header("Idempotency-Key",key)).andReturn().getResponse().getStatus());
            assertEquals(400,mvc.perform(physicalInput(station,"receipt",physicalBody(station,false)).header("Idempotency-Key",key,UUID.randomUUID())).andReturn().getResponse().getStatus());
            assertEquals(403,mvc.perform(physicalInput(station,"current",physicalBody(station,true)).secure(false)).andReturn().getResponse().getStatus());
            assertEquals(403,mvc.perform(physicalInput(station,"current",physicalBody(station,true)).header("Origin","https://foreign.invalid")).andReturn().getResponse().getStatus());
            assertEquals(400,mvc.perform(physicalInput(station,"current"," ".repeat(16385))).andReturn().getResponse().getStatus());
            assertEquals(400,mvc.perform(physicalInput(station,"current",physicalBody(station,true)).queryParam("actorId",key.toString())).andReturn().getResponse().getStatus());
            String duplicate=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(physicalBody(station,true));
            duplicate=duplicate.replace("{","{\"returnVersion\":2,");
            assertEquals(400,mvc.perform(physicalInput(station,"current",duplicate)).andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(physical,sessions,stationSessions);
    }
    @Test void physicalReturnHttpDefaultOffAndScopesFailClosed()throws Exception {
        assertThrows(CustomerProfileHttp.HttpProblem.class,()->new ReturnHandoverHttp(physical,sessions,stationSessions,env));
        var mvc=MockMvcBuilders.standaloneSetup(physicalHttp()).build();
        for(String environment:List.of("PRODUCTION","LOCAL")) {
            env.setProperty("shipping.pilot.environment",environment);
            assertEquals(503,mvc.perform(physicalInput(false,"current",physicalBody(false,true))).andReturn().getResponse().getStatus());
        }
        env.setProperty("shipping.pilot.environment","TEST");env.setProperty("shipping.pilot.return-handover-enabled","false");
        assertEquals(503,mvc.perform(physicalInput(true,"current",physicalBody(true,true))).andReturn().getResponse().getStatus());
        env.setProperty("shipping.pilot.return-handover-enabled","true");
        when(physical.recipientCurrent(any(),any())).thenThrow(new SecurityException("PRIVATE RECIPIENT"));
        var denied=mvc.perform(physicalInput(false,"current",physicalBody(false,true))).andReturn().getResponse();
        assertEquals(404,denied.getStatus());assertFalse(denied.getContentAsString().contains("PRIVATE"));
        when(physical.stationCurrent(any(),any())).thenThrow(new com.elogistic.backend.identity.api.IdentityCommandFailure(
                com.elogistic.backend.identity.api.IdentityCommandFailure.Code.SESSION_INVALID));
        assertEquals(401,mvc.perform(physicalInput(true,"current",physicalBody(true,true))).andReturn().getResponse().getStatus());
        doReturn(new com.elogistic.backend.dispatch.api.ReturnHandovers.Current(
                new com.elogistic.backend.dispatch.api.ReturnHandovers.Selection(UUID.randomUUID(),2,shipment,returned.station(),1,List.of(parcel)),
                "a".repeat(64),null,null,com.elogistic.backend.dispatch.api.ReturnHandovers.Stage.AVAILABLE,true,false))
                .when(physical).recipientCurrent(any(),any());
        assertEquals(503,mvc.perform(physicalInput(false,"current",physicalBody(false,true))).andReturn().getResponse().getStatus());
    }
}
