package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierCounts;
import com.elogistic.backend.finance.api.CashierCounts.*;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Allocation;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Item;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.ReceiptLine;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierCountWorkflow;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class CashierCountHttpTests {
    private final UUID station = UUID.randomUUID(), actor = UUID.randomUUID(), key = UUID.randomUUID(),
            request = UUID.randomUUID(), courier = UUID.randomUUID(), id = UUID.randomUUID(), receipt = UUID.randomUUID();
    private final String path = "/api/v1/finance-operations/sites/" + station + "/remittances/count/";
    private final String origin = "https://test.invalid";
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
            .withProperty("customer.rollout","SANDBOX").withProperty("identity.finance-charges.enabled","true")
            .withProperty("identity.finance-charges.environment","TEST").withProperty("customer.security.origin",origin);
    private final Reference shift = new Reference(UUID.randomUUID(),2), assignment = new Reference(UUID.randomUUID(),1);
    private final Form form = new Form(request,courier,"SIMULATED_VND_1",
            new Original(shift,assignment,List.of(new Item(id,7,100000,100000))));
    private final Command command = new Command(form,List.of(new Observation(id,false,List.of(new Note(50000,2)))));
    private final Receipt result = new Receipt(request,List.of(new ReceiptLine(id,100000,Optional.of(
            new Allocation(receipt,Instant.parse("2026-12-17T04:00:00Z"),100000,100000,0,0,false)))));
    private final String preview = """
        {"requestId":"%s","shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1}"""
            .formatted(request,shift.id(),assignment.id());
    private final String body = """
        {"requestId":"%s","courierId":"%s","policyVersion":"SIMULATED_VND_1","confirmed":true,
         "original":{"shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1,
           "items":[{"collectionId":"%s","assignmentVersion":7,"dueVnd":100000,"declaredVnd":100000}]},
         "observations":[{"collectionId":"%s","zeroConfirmed":false,"notes":[{"denominationVnd":50000,"quantity":2}]}]}"""
            .formatted(request,courier,shift.id(),assignment.id(),id,id);
    private final StaffRequestContext sessions = () -> new StaffRequestContext.Request(UUID.randomUUID(),"private");
    private final CashierCounts finance = mock(CashierCounts.class);
    private final RemittanceAccess access = mock(RemittanceAccess.class);
    private final CashierShiftAccess staff = mock(CashierShiftAccess.class);
    private boolean revoked;
    private final CashierCountWorkflow workflow = new CashierCountWorkflow() {
        private void check(String encoded, UUID site) {
            if (!station.equals(site) || !"private".equals(encoded)) throw new SecurityException();
        }
        public <T> T preview(String token, UUID rid, UUID site, CountWork<T> work) {
            check(token,site);
            return work.apply(actor,access,staff);
        }
        public <T> T confirm(String token, UUID rid, UUID site, UUID original, CountWork<T> work) {
            check(token,site);
            assertEquals(key, original);
            var value = work.apply(actor,access,staff);
            if (revoked) throw new SecurityException("private");
            return value;
        }
        public <T> T receipt(String token, UUID rid, UUID site, UUID original, RemittanceWorkflow.Work<T> work) {
            check(token,site);
            assertEquals(key, original);
            return work.apply(actor,access);
        }
    };

    private MockHttpServletRequestBuilder call(String action, String content) {
        return post(path + action).secure(true).header("Origin",origin).header("X-CSRF-Token","proof")
                .header("Authorization","Bearer private").contentType("application/json").content(content);
    }

    private JsonNode read(MockHttpServletRequestBuilder request, int status) throws Exception {
        var mvc = standaloneSetup(new CashierCountHttp(sessions, workflow, finance, env)).build();
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(status,response.getStatus());
        assertEquals("no-store",response.getHeader("Cache-Control"));
        var raw = response.getContentAsString();
        for (var value : List.of("private","proof",actor.toString(),key.toString(),"notes","confirmed"))
            assertFalse(raw.contains(value));
        var json = JsonMapper.builder().build().readTree(raw);
        if (status != 200) assertEquals(Set.of("code"),json.propertyNames());
        return json;
    }

    @Test void countPreviewAndConfirmationUseIssuedProofs() throws Exception {
        when(finance.preview(access,staff,actor,station,request,shift,assignment)).thenReturn(form);
        var sheet = read(call("preview",preview),200);
        assertEquals(Set.of("requestId","courierId","policyVersion","original"),sheet.propertyNames());
        assertEquals(100000,sheet.get("original").get("items").get(0).get("dueVnd").asLong());
        when(finance.confirm(access,staff,actor,station,key,command)).thenReturn(result);
        var value = read(call("confirm",body).header("Idempotency-Key",key),200);
        assertEquals(receipt.toString(),value.get("lines").get(0).get("count").get("receiptId").asString());
    }

    @Test void recoverOriginalWithoutRepeatingConfirmation() throws Exception {
        when(finance.receipt(access,actor,station,key,command)).thenReturn(result);
        var first = read(call("receipt",body).header("Idempotency-Key",key),200);
        assertEquals(first,read(call("receipt",body).header("Idempotency-Key",key),200));
        verify(finance,times(2)).receipt(access,actor,station,key,command);
        verifyNoMoreInteractions(finance);
    }

    @Test void countRejectsAmbiguousProofTransportAndAmounts() throws Exception {
        read(call("preview",preview).secure(false),403);
        read(call("preview",preview).header("Origin",origin),403);
        read(call("preview",preview).header("Idempotency-Key",key),400);
        read(call("confirm",body),400);
        read(call("receipt",body).header("Idempotency-Key",key,key),400);
        read(call("confirm",body).header("Idempotency-Key",key).queryParam("key","bad"),400);
        for (var bad : List.of(body.replace("true","false"),body.replace("false","true"),
                body.replace("50000","0"),body.replace("50000","9007199254740991"),
                body.replace("quantity","countedVnd"),body.replace("quantity\":2","quantity\":2,\"quantity\":1"),
                body.replace("dueVnd","actor"),body.replace("50000","1.5")))
            read(call("confirm",bad).header("Idempotency-Key",key),400);
        verifyNoInteractions(finance);
    }

    @Test void countConflictAndRevocationNeverDiscloseReceipts() throws Exception {
        when(finance.receipt(access,actor,station,key,command))
                .thenThrow(new IllegalArgumentException("COD_COUNT_RECEIPT_CONFLICT"));
        read(call("receipt",body).header("Idempotency-Key",key),409);
        when(finance.confirm(access,staff,actor,station,key,command)).thenReturn(result);
        revoked = true;
        read(call("confirm",body).header("Idempotency-Key",key),403);
        revoked = false;
        when(finance.confirm(access,staff,actor,station,key,command)).thenReturn(new Receipt(request,List.of()));
        read(call("confirm",body).header("Idempotency-Key",key),503);
    }

    @Test void countRequiresIsolatedFinanceConfiguration() {
        env.setProperty("shipping.pilot.environment","PRODUCTION");
        assertThrows(IllegalStateException.class, () -> new CashierCountHttp(sessions,workflow,finance,env));
    }
}
