package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierAssignments;
import com.elogistic.backend.finance.api.CashierAssignments.*;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierAssignmentWorkflow;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import com.elogistic.backend.finance.api.CashierShiftDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class CashierAssignmentHttpTests {
    private final UUID station = UUID.randomUUID(), actor = UUID.randomUUID(), key = UUID.randomUUID();
    private final String path = "/api/v1/ops/sites/" + station + "/cashier-shifts/";
    private final String origin = "https://test.invalid";
    private final MockEnvironment env = new MockEnvironment().withProperty("shipping.pilot.environment","TEST")
            .withProperty("customer.rollout","SANDBOX").withProperty("identity.operations.enabled","true")
            .withProperty("identity.operations.environment","TEST").withProperty("customer.security.origin",origin);
    private final UUID cashier = UUID.randomUUID();
    private final StaffRequestContext sessions = () -> new StaffRequestContext.Request(UUID.randomUUID(),"private");
    private final CashierAssignments finance = mock(CashierAssignments.class);
    private final CashierShiftDirectory directory = mock(CashierShiftDirectory.class);
    private final CashierShiftDirectory.Access proof = mock(CashierShiftDirectory.Access.class);
    private final CashierShiftAccess staff = mock(CashierShiftAccess.class);
    private final Instant now = Instant.parse("2026-12-18T00:00:00Z");
    private final Reference shift = new Reference(UUID.randomUUID(),1), assignment = new Reference(UUID.randomUUID(),1);
    private final Receipt recorded = new Receipt(shift, assignment, now);
    private final String assign = """
        {"cashierId":"%s","confirmed":true,"assign":{"start":"2026-12-18T00:00:00Z","end":"2026-12-18T01:00:00Z"},"replace":null}"""
            .formatted(cashier);
    private boolean revoked;
    private final CashierAssignmentWorkflow workflow = new CashierAssignmentWorkflow() {
        private void check(String encoded, UUID site) {
            if (!station.equals(site) || !"private".equals(encoded) || revoked) throw new SecurityException();
        }
        public List<Candidate> candidates(String token, UUID rid, UUID site) {
            check(token,site);
            return List.of(new Candidate(cashier,"Cashier A"));
        }
        public <T> T withDirectory(String token, UUID rid, UUID site, Function<CashierShiftDirectory.Access,T> work) {
            check(token,site);
            return work.apply(proof);
        }
        public <T> T withAssignment(String token, UUID rid, UUID site, UUID target, CashierShiftAccess.Action action,
                                     BiFunction<UUID,CashierShiftAccess,T> work) {
            check(token,site);
            assertEquals(cashier,target);
            return work.apply(actor,staff);
        }
    };
    private MockHttpServletRequestBuilder call(String action, String content) {
        return post(path + action).secure(true).header("Origin",origin).header("X-CSRF-Token","proof")
                .header("Authorization","Bearer private").contentType("application/json").content(content);
    }

    private JsonNode read(MockHttpServletRequestBuilder request, int status) throws Exception {
        var mvc = standaloneSetup(new CashierAssignmentHttp(sessions, workflow, directory, finance, env)).build();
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

    @Test void assignmentShowsOnlyCandidateAndShiftFields() throws Exception {
        var people = read(call("candidates","{}"),200);
        assertEquals(Set.of("accountId","displayName"),people.get(0).propertyNames());
        var row = new CashierShiftDirectory.Row(shift,assignment,cashier,now,now.plusSeconds(3600),
                "ASSIGN",null,now,true);
        when(directory.list(proof,station,Optional.empty()))
                .thenReturn(new CashierShiftDirectory.Page(List.of(row),Optional.empty()));
        var page = read(call("list","{\"after\":null}"),200);
        assertTrue(page.get("nextAfter").isNull());
        assertEquals(Set.of("shift","assignment","cashierId","start","end","action","reason","recordedAt",
                "replaceable"),page.get("rows").get(0).propertyNames());
        when(directory.history(proof,station,shift)).thenReturn(List.of(row));
        var prior = read(call("history","{\"shiftId\":\""+shift.id()+"\",\"shiftVersion\":1}"),200);
        assertEquals(page.get("rows"),prior);
        verifyNoInteractions(finance);
    }

    @Test void assignmentRecoversOnlyWithOriginalCommand() throws Exception {
        var plan = new Assign(now,now.plusSeconds(3600));
        when(finance.receipt(staff,actor,station,cashier,key,plan)).thenReturn(recorded);
        var receipt = read(call("receipt",assign).header("Idempotency-Key",key),200);
        verify(finance,never()).confirm(any(),any(),any(),any(),any(),any());
        when(finance.confirm(staff,actor,station,cashier,key,plan)).thenReturn(recorded);
        assertEquals(receipt,read(call("confirm",assign).header("Idempotency-Key",key),200));
        assertEquals(Set.of("shift","assignment","recordedAt"),receipt.propertyNames());
    }

    @Test void reassignmentBindsBothVersions() throws Exception {
        var input = """
            {"cashierId":"%s","confirmed":true,"assign":null,"replace":{"shiftId":"%s","shiftVersion":1,
             "shiftAssignmentId":"%s","shiftAssignmentVersion":1,"reason":"STAFF_CHANGE"}}"""
                .formatted(cashier,shift.id(),assignment.id());
        var plan = new Replace(shift,assignment,"STAFF_CHANGE");
        when(finance.confirm(staff,actor,station,cashier,key,plan)).thenReturn(recorded,
                new Receipt(new Reference(shift.id(),2),new Reference(assignment.id(),2),now));
        read(call("confirm",input).header("Idempotency-Key",key),503);
        read(call("confirm",input).header("Idempotency-Key",key),200);
        read(call("confirm",input.replace("STAFF_CHANGE","custom")).header("Idempotency-Key",key),400);
    }

    @Test void managerDeniesForgedAndRevokedRequests() throws Exception {
        read(call("candidates","{}").secure(false),403);
        read(call("list","{\"after\":null}").header("Idempotency-Key",key),400);
        read(call("candidates","{}").queryParam("extra","1"),400);
        read(call("confirm",assign),400);
        read(call("confirm",assign.replace("true","false")).header("Idempotency-Key",key),400);
        read(call("confirm",assign.replace("01:00:00","00:00:00")).header("Idempotency-Key",key),400);
        read(call("confirm",assign.replace("null","{}")).header("Idempotency-Key",key),400);
        revoked = true;
        read(call("receipt",assign).header("Idempotency-Key",key),403);
        read(call("candidates","{}"),403);
        verifyNoInteractions(finance,directory);
    }

    @Test void managerRequiresIsolatedOperations() {
        env.withProperty("identity.operations.environment","LOCAL");
        assertThrows(RuntimeException.class, () -> new CashierAssignmentHttp(sessions,workflow,directory,finance,env));
        var condition = CashierAssignmentHttp.class.getAnnotation(
                org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertFalse(condition.matchIfMissing());
        assertEquals("true",condition.havingValue());
    }
}
