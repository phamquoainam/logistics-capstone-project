package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.*;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Transport contract only. Stub results do not establish genuine E evidence. */
class FinanceReviewIngressHttpTests {
    final UUID org=UUID.randomUUID(),caseId=UUID.randomUUID(),document=UUID.randomUUID(),key=UUID.randomUUID();
    final String origin="https://localhost";
    final StaffRequestContext.Request current=new StaffRequestContext.Request(UUID.randomUUID(),"test-token");
    final MockEnvironment env=new MockEnvironment().withProperty("identity.finance-charges.environment","TEST")
        .withProperty("identity.finance-charges.enabled","true").withProperty("shipping.pilot.environment","TEST")
        .withProperty("customer.rollout","SANDBOX").withProperty("customer.security.origin",origin);
    MockHttpServletRequestBuilder request(String route,String body){
        return post(route).secure(true).contentType("application/json").content(body)
            .header("Authorization","Bearer test-token").header("Origin",origin)
            .header("X-CSRF-Token","test-csrf").header("Idempotency-Key",key.toString());
    }
    @Test void metadataPublishesAndLooksUpThroughDifferentOwnerMethodsWithReferenceOnlyDisclosure()throws Exception{
        var owner=mock(CodReviewRecords.class);var proof=mock(CodCaseAccess.class);
        var binding=new CodCaseAccess.Binding(CodCaseAccess.Action.COD_CONTROL_RECORD,CodCaseAccess.Operation.CONFIRM,org,caseId,3,key);
        var lookup=new CodCaseAccess.Binding(binding.action(),CodCaseAccess.Operation.RECEIPT,org,caseId,3,key);
        var recorded=new CodReviewRecords.Receipt(UUID.randomUUID(),2);
        when(owner.record(proof,new CodControlRevisions.Command(binding,document,4))).thenReturn(recorded);
        when(owner.receipt(proof,new CodControlRevisions.Command(lookup,document,4))).thenReturn(recorded);
        var mvc=MockMvcBuilders.standaloneSetup(new ReconciliationReviewEvidenceHttp(()->current,(session,b,work)->{
            assertSame(current,session);assertTrue(b.equals(binding)||b.equals(lookup));return work.apply(proof);
        },owner,env)).build();
        String path="/api/v1/finance-operations/organizations/"+org+"/reconciliation/review-evidence/";
        String json="{\"caseId\":\""+caseId+"\",\"caseRevision\":3,\"evidenceId\":\""+document+"\",\"evidenceVersion\":4}";
        for(String op:List.of("record","receipt"))mvc.perform(request(path+op,json))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$.id").value(recorded.id().toString()))
            .andExpect(jsonPath("$.revision").value(2));
        verify(owner).record(proof,new CodControlRevisions.Command(binding,document,4));
        verify(owner).receipt(proof,new CodControlRevisions.Command(lookup,document,4));
        verifyNoMoreInteractions(owner);
        clearInvocations(owner);
        for(String invalid:List.of(json.replace("}",",\"paidVnd\":0}"),json.replace("}",",\"held\":false}"),
                json.replace("\"caseRevision\":3","\"caseRevision\":0"),json.replace("}",",\"evidenceVersion\":4}")))
            mvc.perform(request(path+"record",invalid)).andExpect(status().isBadRequest());
        mvc.perform(request(path+"record",json).queryParam("extra","1")).andExpect(status().isBadRequest());
        mvc.perform(request(path+"record",json).header("Origin","https://foreign.invalid"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(owner);
    }
    @Test void freightUsesOnlyTheAdmittedBindingAndOriginalReviewForApprovalAndRecovery()throws Exception{
        var obligation=UUID.randomUUID();var shipment=UUID.randomUUID();
        var owner=mock(FreightDeductionApprovals.class);var proof=mock(FreightAdjustmentAccess.class);
        var review=new FreightDeductionApprovals.Review(document,1);
        var result=new FreightDeductionApprovals.Receipt(UUID.randomUUID(),1,53000);
        var approve=new FreightAdjustmentAccess.Binding(org,shipment,obligation,FreightAdjustmentAccess.Action.APPROVE,key);
        var recovery=new FreightAdjustmentAccess.Binding(org,shipment,obligation,FreightAdjustmentAccess.Action.RECEIPT,key);
        when(owner.approve(proof,approve,review)).thenReturn(result);
        when(owner.receipt(proof,recovery,review)).thenReturn(Optional.of(result));
        var mvc=MockMvcBuilders.standaloneSetup(new FreightDeductionHttp(()->current,(session,due,action,k,work)->{
            assertSame(current,session);assertEquals(obligation,due);assertEquals(key,k);
            return work.apply(proof,action==FreightAdjustmentAccess.Action.APPROVE?approve:recovery);
        },owner,env)).build();
        String path="/api/v1/finance-operations/freight/"+obligation+"/";
        String json="{\"reviewId\":\""+document+"\",\"reviewRevision\":1}";
        for(String op:List.of("approve","receipt"))mvc.perform(request(path+op,json))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.length()").value(3)).andExpect(jsonPath("$.approvedVnd").value("53000"));
        verify(owner).approve(proof,approve,review);verify(owner).receipt(proof,recovery,review);verifyNoMoreInteractions(owner);
        clearInvocations(owner);
        for(String invalid:List.of(json.replace("}",",\"amountVnd\":1}"),json.replace("}",",\"organizationId\":\""+org+"\"}")))
            mvc.perform(request(path+"approve",invalid)).andExpect(status().isBadRequest());
        verifyNoInteractions(owner);
        var denied=MockMvcBuilders.standaloneSetup(new FreightDeductionHttp(()->current,(session,due,action,k,work)->{
            throw new SecurityException();
        },owner,env)).build();
        denied.perform(request(path+"approve",json)).andExpect(status().isForbidden());
        denied.perform(request(path+"receipt",json)).andExpect(status().isForbidden());
        verifyNoInteractions(owner);
    }
}
