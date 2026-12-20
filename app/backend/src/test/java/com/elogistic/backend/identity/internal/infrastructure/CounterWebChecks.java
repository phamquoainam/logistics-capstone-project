package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.web.StationCounterHttp;
import java.util.Map;
import java.util.UUID;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Spring MVC contract over the same PG18 workflow. The OPS filter has separate transport tests. */
final class CounterWebChecks {
    private final JsonMapper json = JsonMapper.builder().build();
    private final StationCounterHttp controller;
    private final MockMvc web;
    private final String path;

    CounterWebChecks(StationCounterHttp.Desk desk, OperationalStaffAdmission session, String token) {
        controller = new StationCounterHttp(() -> new StaffRequestContext.Request(randomUUID(),token),session,desk);
        web = MockMvcBuilders.standaloneSetup(controller).build();
        var scope = desk.selected().scope();
        path = "/api/v1/ops/sites/"+scope.counter().station().id()+"/counter/"+scope.transaction().id()+"/";
    }

    private MockHttpServletResponse postTo(String path, String action, String recovery, UUID key,
                                            Map<String,?> data, int status) {
        var req = post(path+action).secure(true).contentType("application/json")
                .header("If-Match",(action.equals("revision") || "revision".equals(recovery)) ? "\"i0\"" : "\"i1\"")
                .content(json.writeValueAsBytes(data));
        if (key != null) req.header("Idempotency-Key",key);
        if (recovery != null) req.header("X-Counter-Operation",recovery);
        try {
            var response = web.perform(req).andReturn().getResponse();
            assertEquals(status,response.getStatus(),action);
            return response;
        } catch (Exception failure) {
            throw new AssertionError(action,failure);
        }
    }

    JsonNode submit(String action, UUID key, Map<String,?> data) {
        return json.readTree(postTo(path,action,null,key,data,200).getContentAsByteArray());
    }

    JsonNode recover(String action, UUID key, Map<String,?> data) {
        return json.readTree(postTo(path,"receipt",action,key,data,200).getContentAsByteArray());
    }

    void missingReceipt(String action, UUID key, Map<String,?> data) {
        postTo(path,"receipt",action,key,data,409);
    }

    byte[] labels(UUID paymentKey) {
        var response = postTo(path,"labels",null,null,Map.of("paymentKey",paymentKey),200);
        assertEquals("application/pdf",response.getContentType());
        assertEquals("private, no-store",response.getHeader("Cache-Control"));
        return response.getContentAsByteArray();
    }

    void invalidRevision(UUID key) {
        postTo(path,"revision",null,key,Map.of("checkedInPerson",true,"consent",false),400);
        postTo(path,"revision",null,key,Map.of("checkedInPerson",true,"consent",true,"operator",randomUUID()),400);
        postTo(path.replaceFirst("/sites/[^/]+/","/sites/"+randomUUID()+"/"),"revision",null,key,Map.of(),403);
        postTo(path,"receipt","revision",key,Map.of(),400);
    }

    void withdraw(UUID key, Map<String,?> data) {
        controller.withdrawPayment();
        postTo(path,"receipt","payment",key,data,403);
    }

    void rejected(String action, UUID key, Map<String,?> data, int status) {
        postTo(path,action,null,key,data,status);
    }
}
