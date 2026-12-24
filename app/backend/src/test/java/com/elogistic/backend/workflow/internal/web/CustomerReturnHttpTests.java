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
}
