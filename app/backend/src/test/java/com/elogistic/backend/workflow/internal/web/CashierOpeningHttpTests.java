package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierOpenings;
import com.elogistic.backend.finance.api.CashierOpenings.*;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierOpeningWorkflow;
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

class CashierOpeningHttpTests {
    private final UUID station = UUID.randomUUID(), actor = UUID.randomUUID(), key = UUID.randomUUID();
    private final String path = "/api/v1/finance-operations/sites/" + station + "/remittances/opening/";
    private final String origin = "https://test.invalid";
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
            .withProperty("customer.rollout","SANDBOX").withProperty("identity.finance-charges.enabled","true")
            .withProperty("identity.finance-charges.environment","TEST").withProperty("customer.security.origin",origin);
    private final Reference shift = new Reference(UUID.randomUUID(),2), assignment = new Reference(UUID.randomUUID(),1);
    private final Reference opened = new Reference(shift.id(),3);
    private final String body = """
        {"shiftId":"%s","shiftVersion":2,"shiftAssignmentId":"%s","shiftAssignmentVersion":1,"confirmed":true}"""
            .formatted(shift.id(),assignment.id());
    private final Receipt recorded = new Receipt(opened, assignment, Instant.parse("2026-12-18T00:00:00Z"));
    private final StaffRequestContext sessions = () -> new StaffRequestContext.Request(UUID.randomUUID(),"private");
    private final CashierOpenings finance = mock(CashierOpenings.class);
    private final CashierShiftAccess staff = mock(CashierShiftAccess.class);
    private boolean revoked;
    private final CashierOpeningWorkflow workflow = new CashierOpeningWorkflow() {
        private void check(String encoded, UUID site) {
            if (!station.equals(site) || !"private".equals(encoded)) throw new SecurityException();
        }
        public <T> T current(String token, UUID rid, UUID site, Work<T> work) {
            check(token,site);
            return work.apply(actor,staff);
        }
        public <T> T confirm(String token, UUID rid, UUID site, UUID original, Work<T> work) {
            check(token,site);
            assertEquals(key, original);
            var value = work.apply(actor,staff);
            if (revoked) throw new SecurityException("private");
            return value;
        }
        public <T> T receipt(String token, UUID rid, UUID site, UUID original, Work<T> work) {
            check(token,site);
            assertEquals(key, original);
            return work.apply(actor,staff);
        }
    };

    private MockHttpServletRequestBuilder call(String action, String content) {
        return post(path + action).secure(true).header("Origin",origin).header("X-CSRF-Token","proof")
                .header("Authorization","Bearer private").contentType("application/json").content(content);
    }

    private JsonNode read(MockHttpServletRequestBuilder request, int status) throws Exception {
        var mvc = standaloneSetup(new CashierOpeningHttp(sessions, workflow, finance, env)).build();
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

    @Test void openingOnlyDisclosesCurrentDesk() throws Exception {
        when(finance.current(staff,actor,station)).thenReturn(new Desk(shift,assignment,
                recorded.recordedAt(),recorded.recordedAt().plusSeconds(600),false));
        var result = read(call("current","{}"),200);
        assertEquals(Set.of("shift","assignment","start","end","open"),result.propertyNames());
        assertFalse(result.get("open").booleanValue());
        assertEquals(shift.id().toString(),result.get("shift").get("id").asString());
        verify(finance).current(staff, actor, station);
        verifyNoMoreInteractions(finance);
    }

    @Test void openingConfirmationAndLookupAreSeparate() throws Exception {
        when(finance.confirm(staff,actor,station,key,shift,assignment)).thenReturn(recorded);
        when(finance.receipt(staff,actor,station,key,shift,assignment)).thenReturn(recorded);
        var written = read(call("confirm",body).header("Idempotency-Key",key),200);
        assertEquals(Set.of("shift","assignment","recordedAt"),written.propertyNames());
        assertEquals(3,written.get("shift").get("version").asLong());
        assertEquals(written,read(call("receipt",body).header("Idempotency-Key",key),200));
        verify(finance).confirm(staff,actor,station,key,shift,assignment);
        verify(finance).receipt(staff,actor,station,key,shift,assignment);
        verifyNoMoreInteractions(finance);
    }

    @Test void openingRejectsCallerAuthorityAndAmbiguousRequests() throws Exception {
        read(call("current","{}").header("Idempotency-Key",key),400);
        read(call("current","{}").queryParam("station","a"),400);
        read(call("current","{}").secure(false),403);
        read(call("current","{}").header("X-CSRF-Token","second"),403);
        read(call("current","{}").header("Origin","https://other.invalid"),403);
        read(call("current","{}").header("Authorization","Bearer other"),403);
        read(call("current","{}").content("{\"cashierId\":null}"),400);
        for (String route : List.of("confirm","receipt")) {
            read(call(route,body),400);
            read(call(route,body).header("Idempotency-Key",key,key),400);
            read(call(route,body.replace("true","false")).header("Idempotency-Key",key),400);
            read(call(route,body.replace("true","true,\"actor\":0")).header("Idempotency-Key",key),400);
            read(call(route,body.replace(":2,",":0,")).header("Idempotency-Key",key),400);
        }
        verifyNoInteractions(finance);
    }

    @Test void openingRejectsRevocationAndMismatchedResult() throws Exception {
        when(finance.confirm(staff,actor,station,key,shift,assignment)).thenReturn(recorded);
        revoked = true;
        read(call("confirm",body).header("Idempotency-Key",key),403);
        when(finance.receipt(staff,actor,station,key,shift,assignment))
                .thenReturn(new Receipt(shift,assignment,recorded.recordedAt()));
        read(call("receipt",body).header("Idempotency-Key",key),503);
    }

    @Test void openingRequiresIsolatedConfiguration() {
        env.setProperty("shipping.pilot.environment","PRODUCTION");
        assertThrows(IllegalStateException.class, () -> new CashierOpeningHttp(sessions,workflow,finance,env));
    }
}
