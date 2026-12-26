package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnApprovals;
import com.elogistic.backend.workflow.internal.StationReturnApprovalWorkflow;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StationReturnApprovalHttpTests {
    private final UUID station=UUID.randomUUID(),action=UUID.randomUUID(),key=UUID.randomUUID();
    private final StationReturnApprovalWorkflow workflow=mock(StationReturnApprovalWorkflow.class);
    private final StaffRequestContext sessions=mock(StaffRequestContext.class);
    private final StaffRequestContext.Request actor=new StaffRequestContext.Request(UUID.randomUUID(),"test-ops");
    private final MockEnvironment env=new MockEnvironment().withProperty("identity.security.origin","https://localhost")
            .withProperty("shipping.pilot.environment","TEST").withProperty("customer.rollout","SANDBOX")
            .withProperty("shipping.pilot.return-handover-enabled","true");
    private final String base="/api/v1/ops/sites/"+station+"/returns/"+action+"/";
    private final ReturnApprovals.Command command=new ReturnApprovals.Command(new Revision(action,1),key);
    private final ReturnApprovals.Receipt saved=new ReturnApprovals.Receipt(new Revision(action,2),UUID.randomUUID(),Instant.EPOCH);
    private final StationReturnApprovalHttp http=new StationReturnApprovalHttp(workflow,sessions,env);
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder input(String operation,String body) {
        var request=post(base+operation).secure(true).header("Origin","https://localhost").contentType("application/json").content(body);
        return operation.equals("approval-current")?request:request.header("Idempotency-Key",key);
    }
    @Test void currentSupportsReloadAndReceiptMissNeverApproves()throws Exception {
        when(sessions.current()).thenReturn(actor);
        when(workflow.current(actor,station,command.request())).thenReturn(Optional.empty(),Optional.of(saved));
        when(workflow.receipt(actor,station,command)).thenReturn(Optional.empty());
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(String status:List.of("REQUESTED","APPROVED")) {
            var response=mvc.perform(input("approval-current","{\"requestVersion\":1}")).andReturn().getResponse();
            assertEquals(200,response.getStatus());assertTrue(response.getHeader("Cache-Control").contains("no-store"));
            var json=tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.getContentAsString());
            assertEquals(Set.of("returnId","returnVersion","status","receiptId","decidedAt"),json.propertyNames());
            assertEquals(status,json.path("status").asString());assertFalse(response.getContentAsString().contains(key.toString()));
        }
        var miss=mvc.perform(input("approval-receipt","{\"requestVersion\":1,\"acknowledged\":true}")).andReturn().getResponse();
        assertEquals(204,miss.getStatus());assertTrue(miss.getHeader("Cache-Control").contains("no-store"));
        verify(workflow,never()).approve(any(),any(),any());
    }
    @Test void approvalUsesOnlyCurrentSessionAndCanonicalCaseCommand()throws Exception {
        when(sessions.current()).thenReturn(actor);when(workflow.approve(actor,station,command)).thenReturn(saved);
        var response=MockMvcBuilders.standaloneSetup(http).build().perform(
                input("approve","{\"requestVersion\":1,\"acknowledged\":true}")).andReturn().getResponse();
        assertEquals(200,response.getStatus());assertTrue(response.getContentAsString().contains(saved.receiptId().toString()));
        assertFalse(response.getContentAsString().contains(key.toString()));
        verify(workflow).approve(actor,station,command);verifyNoMoreInteractions(workflow);
    }
    @Test void rejectsUntrustedTransportPayloadAndMissingAcknowledgementBeforeWorkflow()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();
        for(String body:List.of("{}","{\"requestVersion\":2,\"acknowledged\":true}",
                "{\"requestVersion\":1,\"acknowledged\":false}",
                "{\"requestVersion\":1,\"acknowledged\":true,\"actorId\":\"other\"}",
                "{\"requestVersion\":1,\"requestVersion\":1,\"acknowledged\":true}"," ".repeat(513)))
            assertEquals(400,mvc.perform(input("approve",body)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(input("approve","{}").secure(false)).andReturn().getResponse().getStatus());
        assertEquals(400,mvc.perform(input("approval-current","{\"requestVersion\":1}").queryParam("actor","other")).andReturn().getResponse().getStatus());
        verifyNoInteractions(workflow);
    }
    @Test void switchRevocationAndInternalErrorsFailClosedWithFiniteDisclosure()throws Exception {
        var mvc=MockMvcBuilders.standaloneSetup(http).build();env.setProperty("shipping.pilot.return-handover-enabled","false");
        assertEquals(503,mvc.perform(input("approval-current","{\"requestVersion\":1}")).andReturn().getResponse().getStatus());
        verifyNoInteractions(workflow);env.setProperty("shipping.pilot.return-handover-enabled","true");
        when(sessions.current()).thenReturn(actor);when(workflow.current(actor,station,command.request()))
                .thenThrow(new IllegalStateException("PRIVATE_RETURN_SOURCE"));
        var response=mvc.perform(input("approval-current","{\"requestVersion\":1}")).andReturn().getResponse();
        assertEquals(503,response.getStatus());assertEquals("{\"code\":\"RETURN_SOURCE_UNAVAILABLE\"}",response.getContentAsString());
    }
}
