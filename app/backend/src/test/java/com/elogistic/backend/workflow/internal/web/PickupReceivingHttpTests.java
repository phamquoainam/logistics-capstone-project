package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.workflow.internal.PickupReceivingWorkflow;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Adapter contract only. No assertion here substitutes for a genuine browser session. */
class PickupReceivingHttpTests {
    private final OperationalStaffAdmission.Context ops = new OperationalStaffAdmission.Context(randomUUID(), randomUUID(),
            new OperationalStaffAdmission.Subject(randomUUID(), "clerk", 2));
    private final PickupReceivingWorkflow workflow = mock(PickupReceivingWorkflow.class);
    private boolean denied, live;
    private int activity;
    private final OperationalStaffAdmission staff = new OperationalStaffAdmission() {
        @Override public <T> T execute(String token, UUID request, Function<Context,T> work) {
            if (denied) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
            assertEquals("ops", token);
            assertEquals(ops.requestId(), request);
            live = true;
            try { return work.apply(ops); } finally { live = false; }
        }
        @Override public void meaningfulAction(Context c) {
            assertSame(ops, c);
            assertTrue(live);
            activity++;
        }
    };
    private final PickupReceivingHttp http = new PickupReceivingHttp(staff,
            () -> new StaffRequestContext.Request(ops.requestId(), "ops"), workflow);
    private final UUID site = randomUUID(), proof = randomUUID(), scanId = randomUUID(), key = randomUUID();
    private final String path = site.toString(), id = proof.toString();
    private final Selection selected = new Selection(new Ref(site, 5), new Ref(randomUUID(), 2),
            new Ref(randomUUID(), 3), new Ref(randomUUID(), 1), proof);
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final String code = "AP-P-" + "a".repeat(32);
    private final String original = """
            {"stationVersion":5,"request":{"id":"%s","version":2},"assignment":{"id":"%s","version":3},"attempt":{"id":"%s","version":1}"""
            .formatted(selected.request().id(), selected.assignment().id(), selected.attempt().id());
    private final String scan = original + ",\"parcelId\":\"" + parcel.parcelId() + "\",\"shipmentId\":\""
            + parcel.shipmentId() + "\",\"barcode\":\"" + code + "\"}";
    private final String confirm = original + ",\"scanIds\":[\"" + scanId + "\"]}";
    private final Receipt receipt = new Receipt(randomUUID(), proof, parcel.shipmentId(), 5, Instant.now(), 1);

    private MockHttpServletRequest post(String body) {
        var request = new MockHttpServletRequest();
        request.setContentType("application/json");
        request.addHeader("Idempotency-Key", key.toString());
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static void rejects(int status, String code, Executable run) {
        var problem = assertThrows(CustomerProfileHttp.HttpProblem.class, run);
        assertEquals(status, problem.status);
        assertEquals(code, problem.code);
        assertNull(problem.getCause());
    }

    @Test void scanAndConfirmUseExactVersionsAndOriginalKeyWhileRecoveryOnlyReads() {
        var saved = new Scanned(scanId, parcel, Instant.now());
        when(workflow.scan(ops, key, selected, parcel, code)).thenReturn(saved);
        when(workflow.confirm(ops, key, selected, List.of(scanId))).thenReturn(receipt);
        when(workflow.recover(ops, key, selected)).thenReturn(receipt);
        assertEquals(saved, http.scan(path, id, post(scan)).getBody());
        assertEquals(receipt, http.confirm(path, id, post(confirm)).getBody());
        var result = http.recover(path, id, post(original + "}"));
        assertEquals(receipt, result.getBody());
        assertEquals("no-store", result.getHeaders().getCacheControl());
        assertEquals(2, activity);
        assertFalse(live);
        verify(workflow).confirm(ops, key, selected, List.of(scanId));
    }

    @Test void malformedOrForgedScansNeverReachWorkflow() {
        for (var value : List.of(scan + "{}", scan + " ".repeat(65536),
                scan.replace(code, "invalid"), scan.replace("\"stationVersion\":5", "\"stationVersion\":5,\"stationVersion\":6"),
                scan.replace("\"stationVersion\":5", "\"stationVersion\":9007199254740992"),
                scan.replace("\"version\":2", "\"version\":2.0"),
                scan.replace("\"version\":2", "\"version\":2,\"actorId\":null"),
                scan.replace("\"version\":1", "\"version\":\"1\""), scan.replace("\"barcode\"", "\"actorId\""))) {
            rejects(400, "VALIDATION_FAILED", () -> http.scan(path, id, post(value)));
        }
        var extra = post(scan);
        extra.addParameter("permission", "SITE_READ");
        rejects(400, "VALIDATION_FAILED", () -> http.scan(path, id, extra));
        verifyNoInteractions(workflow);
    }

    @Test void confirmationRequiresOneKeyAndANonemptyDistinctSet() {
        var missing = post(confirm);
        missing.removeHeader("Idempotency-Key");
        var duplicate = post(confirm);
        duplicate.addHeader("Idempotency-Key", key.toString());
        for (var request : List.of(missing, duplicate, post(confirm.replace("\"" + scanId + "\"", "")),
                post(confirm.replace(scanId.toString(), scanId + "\",\"" + scanId)))) {
            rejects(400, "VALIDATION_FAILED", () -> http.confirm(path, id, request));
        }
        rejects(400, "VALIDATION_FAILED", () -> http.recover(path, id, post(confirm)));
        verifyNoInteractions(workflow);
    }

    @Test void listingIsBoundedAndReadsRejectBodiesAndQueryAuthority() {
        var page = new Page(List.of(), null);
        when(workflow.pending(ops, site, null, 25)).thenReturn(page);
        assertEquals(page, http.pending(path, new MockHttpServletRequest()).getBody());
        var request = new MockHttpServletRequest();
        request.addParameter("limit", "51");
        rejects(400, "VALIDATION_FAILED", () -> http.pending(path, request));
        request.addParameter("limit", "1");
        rejects(400, "VALIDATION_FAILED", () -> http.pending(path, request));
        rejects(400, "VALIDATION_FAILED", () -> http.detail(path, id, post("{}")));
        rejects(400, "VALIDATION_FAILED", () -> http.receipt(path, id, request));
        verify(workflow).pending(ops, site, null, 25);
        verifyNoMoreInteractions(workflow);
    }

    @Test void admissionPrecedesParsingAndUnknownSourcesAreNeverEmptyOrSuccessful() {
        denied = true;
        rejects(401, "SESSION_INVALID", () -> http.scan(path, id, post("bad")));
        verifyNoInteractions(workflow);
        denied = false;
        when(workflow.detail(ops, site, proof)).thenThrow(new ScopeChanged());
        rejects(403, "AUTHORITY_REQUIRED", () -> http.detail(path, id, new MockHttpServletRequest()));
        when(workflow.pending(ops, site, null, 25)).thenThrow(new IllegalStateException("private"));
        rejects(503, "PICKUP_RECEIVING_UNAVAILABLE", () -> http.pending(path, new MockHttpServletRequest()));
        rejects(503, "PICKUP_RECEIVING_UNAVAILABLE", () -> http.recover(path, id, post(original + "}")));
        assertEquals(0, activity);
    }

    @Test void mvcRoutesReturnNoStoreAndUseTheSharedProblemEnvelope() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(http)
                .setControllerAdvice(new OnboardingHttpErrors()).build();
        var root = "/api/v1/ops/sites/" + site + "/pickup-receiving";
        when(workflow.pending(ops, site, null, 25)).thenReturn(new Page(List.of(), null));
        when(workflow.confirm(ops, key, selected, List.of(scanId))).thenThrow(new Rejected(Reason.MISSING_SCAN));
        when(workflow.recover(ops, key, selected)).thenReturn(receipt);
        var list = mvc.perform(get(root)).andReturn().getResponse();
        assertEquals(200, list.getStatus());
        assertEquals("no-store", list.getHeader("Cache-Control"));
        assertTrue(list.getContentAsString().contains("\"items\":[]"));
        var rejected = mvc.perform(MockMvcRequestBuilders.post(root + "/" + proof + "/confirm")
                .contentType("application/json").header("Idempotency-Key", key).content(confirm))
                .andReturn().getResponse();
        assertEquals(409, rejected.getStatus());
        assertEquals("no-store", rejected.getHeader("Cache-Control"));
        assertTrue(rejected.getContentAsString().contains("MISSING_SCAN"));
        assertFalse(rejected.getContentAsString().contains(scanId.toString()));
        var result = mvc.perform(MockMvcRequestBuilders.post(root + "/" + proof + "/recovery")
                .contentType("application/json").header("Idempotency-Key", key).content(original + "}"))
                .andReturn().getResponse();
        assertEquals(200, result.getStatus());
        assertTrue(result.getContentAsString().contains(receipt.receiptId().toString()));
        assertFalse(result.getContentAsString().contains(ops.actor().accountId().toString()));
        assertFalse(result.getContentAsString().contains("tracking"));
        assertEquals(0, activity);
    }

    @Test void selectionConflictsReturnSafeReasonsWithoutRecordingActivity() {
        when(workflow.confirm(ops, key, selected, List.of(scanId))).thenThrow(new Rejected(Reason.MISSING_SCAN))
                .thenThrow(new Rejected(Reason.PRECONDITION_STALE));
        rejects(409, "MISSING_SCAN", () -> http.confirm(path, id, post(confirm)));
        rejects(412, "PRECONDITION_STALE", () -> http.confirm(path, id, post(confirm)));
        assertEquals(0, activity);
    }
}
