package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.dispatch.api.CourierSites;
import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackInbox;
import com.elogistic.backend.dispatch.api.StationHandbackInbox.*;
import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class StationHandbackHttpTests {
    private final UUID site = UUID.randomUUID(), confirmation = UUID.randomUUID(), actor = UUID.randomUUID();
    private final UUID request = UUID.randomUUID(), session = UUID.randomUUID();
    private final String path = "/api/v1/ops/sites/" + site + "/handbacks";
    private final StationHandbackInbox inbox = mock(StationHandbackInbox.class);
    private final Object resource = new Object();
    private final Admission ops = new Admission();
    private final StationHandbackHttp http = new StationHandbackHttp(ops,
            () -> new StaffRequestContext.Request(request, "issued"), inbox);

    private final class Admission implements OperationalStaffAdmission {
        private Context live;
        private boolean revoke;
        public <T> T execute(String encoded, UUID correlation, Function<Context,T> work) {
            assertEquals("issued", encoded);
            assertEquals(request, correlation);
            live = new Context(request, session, new Subject(actor, "test", 7));
            try {
                var value = work.apply(live);
                if (revoke) throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);
                return value;
            } finally { live = null; }
        }
        public void requireCurrent(Context context) {
            if (live == null || context != live) throw new IllegalStateException();
        }
        public void requireCurrent(Context context, Object tx) {
            requireCurrent(context);
            assertSame(resource, tx);
        }
    }

    @Test void selectionRequiresPairedCanonicalCursorAndNoOtherInput() {
        for (String size : List.of("0", "21", "+2", "01", "1.0", "9223372036854775808")) {
            var q = new MockHttpServletRequest();
            q.addParameter("limit", size);
            invalid(() -> http.pending(site.toString(), q));
        }
        for (String key : List.of("clerk", "scan", "request", "after", "stationVersion", "courier")) {
            var q = new MockHttpServletRequest();
            q.addParameter(key, confirmation.toString());
            invalid(() -> http.pending(site.toString(), q));
            invalid(() -> http.detail(site.toString(), confirmation.toString(), q));
        }
        var duplicate = new MockHttpServletRequest();
        duplicate.addParameter("limit", "1", "2");
        invalid(() -> http.pending(site.toString(), duplicate));
        var body = new MockHttpServletRequest();
        body.setContent(new byte[]{1});
        invalid(() -> http.pending(site.toString(), body));
        var header = new MockHttpServletRequest();
        header.addHeader("Idempotency-Key", UUID.randomUUID().toString());
        invalid(() -> http.detail(site.toString(), confirmation.toString(), header));
        verifyNoInteractions(inbox);
    }

    @Test void selectionBindsCurrentOpsAndExpiresAccessOnReturn() {
        var cursor = new Cursor(confirmation, 4);
        var q = new MockHttpServletRequest();
        q.addParameter("after", confirmation.toString());
        q.addParameter("stationVersion", "4");
        q.addParameter("limit", "1");
        var observed = new java.util.concurrent.atomic.AtomicReference<OpsAccess>();
        var page = new Page(4, List.of(), null);
        when(inbox.pending(any(), eq(site), eq(cursor), eq(1))).thenAnswer(call -> {
            OpsAccess access = call.getArgument(0);
            observed.set(access);
            access.requireCurrent(resource);
            assertEquals(actor, access.accountId());
            assertEquals(session, access.sessionId());
            assertEquals(request, access.requestId());
            assertEquals(7, access.securityVersion());
            return page;
        });
        var result = http.pending(site.toString(), q);
        assertEquals("no-store", result.getHeaders().getCacheControl());
        assertEquals(page, result.getBody());
        assertThrows(IllegalStateException.class, () -> observed.get().requireCurrent(resource));
    }

    @Test void detailWireExposesOnlyClerkProjectionAndNeverCaches() throws Exception {
        var summary = new Summary(confirmation, UUID.randomUUID(), 1, Instant.now());
        var parcel = new Parcel(UUID.randomUUID(), null, null);
        when(inbox.detail(any(), eq(site), eq(confirmation))).thenReturn(new Detail(3, summary, List.of(parcel)));
        var mvc = MockMvcBuilders.standaloneSetup(http).setControllerAdvice(new OnboardingHttpErrors()).build();
        var result = mvc.perform(get(path + "/" + confirmation).secure(true)).andReturn().getResponse();
        assertEquals(200, result.getStatus());
        assertEquals("no-store", result.getHeader("Cache-Control"));
        var json = tools.jackson.databind.json.JsonMapper.builder().build().readTree(result.getContentAsString());
        assertEquals(Set.of("stationVersion", "summary", "parcels"), json.propertyNames());
        assertEquals(Set.of("confirmation","shipment","count","confirmedAt"), json.get("summary").propertyNames());
        assertEquals(Set.of("parcel","scan","scannedAt"), json.get("parcels").get(0).propertyNames());
        assertEquals(parcel.parcel().toString(), json.get("parcels").get(0).get("parcel").asString());
    }

    @Test void lateRevocationAndMissingEvidenceNeverReturnSuccessfulEmptyPage() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(http).setControllerAdvice(new OnboardingHttpErrors()).build();
        when(inbox.pending(any(), eq(site), isNull(), eq(20))).thenReturn(null)
                .thenThrow(new CourierSites.ScopeChanged()).thenThrow(new IllegalStateException("hidden"))
                .thenReturn(new Page(1, List.of(), null));
        for (int status : List.of(503, 403, 503, 401)) {
            ops.revoke = status == 401;
            var response = mvc.perform(get(path).secure(true)).andReturn().getResponse();
            assertEquals(status, response.getStatus());
            assertEquals("no-store", response.getHeader("Cache-Control"));
            assertFalse(response.getContentAsString().contains("hidden"));
            assertFalse(response.getContentAsString().contains("items"));
        }
    }

    @Test void scanRecoveryRequiresExactLocatorAndReturnsOnlyCommittedId() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(http).setControllerAdvice(new OnboardingHttpErrors()).build();
        var key = UUID.randomUUID();
        var shipment = UUID.randomUUID();
        var parcel = UUID.randomUUID();
        var label = "AP-P-" + parcel.toString().replace("-", "");
        var scan = UUID.randomUUID();
        var locator = new ScanLookup(4, confirmation, shipment, parcel, key, label);
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var body = json.writeValueAsString(Map.of("operation", "SCAN", "confirmation", confirmation,
                "stationVersion", 4, "shipment", shipment, "parcel", parcel, "label", label));
        String endpoint = path + "/recovery";
        for (var malformed : List.of(body.replace("SCAN", "CONFIRM"), body + "{}",
                body.replace("{", "{\"clerk\":1,"), body.replace("{", "{\"operation\":\"SCAN\","),
                body.replace(label, "bad"), body + " ".repeat(1025))) {
            var result = mvc.perform(post(endpoint).secure(true).contentType("application/json")
                    .header("Idempotency-Key", key).content(malformed)).andReturn().getResponse();
            assertEquals(400, result.getStatus());
            assertFalse(result.getContentAsString().contains(label));
        }
        for (var rejected : List.of(post(endpoint), post(endpoint).header("Idempotency-Key", key, key),
                post(endpoint).header("Idempotency-Key", key).param("request", request.toString()))) {
            assertEquals(400, mvc.perform(rejected.secure(true).contentType("application/json")
                    .content(body)).andReturn().getResponse().getStatus());
        }
        verifyNoInteractions(inbox);
        assertFalse(locator.toString().contains(label));
        when(inbox.recoverScan(any(), eq(site), eq(locator))).thenReturn(scan);
        for (boolean expired : List.of(false, true)) {
            ops.revoke = expired;
            var result = mvc.perform(post(endpoint).secure(true).contentType("application/json")
                    .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
            assertEquals(expired ? 401 : 200, result.getStatus());
            assertEquals("no-store", result.getHeader("Cache-Control"));
            if (expired) assertFalse(result.getContentAsString().contains(scan.toString()));
            else assertEquals(json.valueToTree(Map.of("scan", scan.toString())), json.readTree(result.getContentAsString()));
        }
        verify(inbox, times(2)).recoverScan(any(), eq(site), eq(locator));
        verifyNoMoreInteractions(inbox);
        ops.revoke = false;
        when(inbox.scan(any(), eq(site), eq(locator))).thenReturn(scan);
        var saved = mvc.perform(post(path + "/scans").secure(true).contentType("application/json")
                .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
        assertEquals(200, saved.getStatus());
        assertEquals("no-store", saved.getHeader("Cache-Control"));
        assertEquals(json.valueToTree(Map.of("scan", scan.toString())), json.readTree(saved.getContentAsString()));
        verify(inbox).scan(any(), eq(site), eq(locator));
        verifyNoMoreInteractions(inbox);
    }

    private static void invalid(Runnable call) {
        var failure = assertThrows(CustomerProfileHttp.HttpProblem.class, call::run);
        assertEquals(400, failure.status);
    }

    @Test void confirmationRequiresConsentAndRecoversOnlyTheOriginalMinimalReceipt() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(http).setControllerAdvice(new OnboardingHttpErrors()).build();
        var key = UUID.randomUUID();
        var shipment = UUID.randomUUID();
        var incoming = List.of(UUID.randomUUID(), UUID.randomUUID());
        var locator = new ConfirmationLookup(4, confirmation, shipment, key, incoming, true);
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var body = json.writeValueAsString(Map.of("operation", "CONFIRM", "confirmation", confirmation,
                "stationVersion", 4, "shipment", shipment, "scanIds", incoming, "confirmed", true));
        var receipt = new StationReceipt(UUID.randomUUID(), 2);
        for (String route : List.of("/confirm", "/recovery")) {
            for (var invalid : List.of(body.replace("true", "false"), body.replace("true", "1"),
                    body.replace(incoming.getLast().toString(), incoming.getFirst().toString()),
                    body.replace("CONFIRM", "SCAN"), body.replace("{", "{\"clerk\":1,"), body + "{}")) {
                assertEquals(400, mvc.perform(post(path + route).secure(true).contentType("application/json")
                        .header("Idempotency-Key", key).content(invalid)).andReturn().getResponse().getStatus());
            }
        }
        assertEquals(400, mvc.perform(post(path + "/scans").secure(true).contentType("application/json")
                .header("Idempotency-Key", key).content(body)).andReturn().getResponse().getStatus());
        verifyNoInteractions(inbox);
        when(inbox.confirm(any(), eq(site), eq(locator))).thenReturn(receipt);
        when(inbox.recoverConfirmation(any(), eq(site), eq(locator))).thenReturn(receipt);
        for (String route : List.of("/confirm", "/recovery")) {
            var response = mvc.perform(post(path + route).secure(true).contentType("application/json")
                    .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
            assertEquals(200, response.getStatus());
            assertEquals("no-store", response.getHeader("Cache-Control"));
            var result = json.readTree(response.getContentAsString());
            assertEquals(Set.of("receipt", "count"), result.propertyNames());
            assertEquals(receipt.receipt().toString(), result.get("receipt").asString());
            assertEquals(2, result.get("count").asInt());
        }
        ops.revoke = true;
        var expired = mvc.perform(post(path + "/recovery").secure(true).contentType("application/json")
                .header("Idempotency-Key", key).content(body)).andReturn().getResponse();
        assertEquals(401, expired.getStatus());
        assertFalse(expired.getContentAsString().contains(receipt.receipt().toString()));
        verify(inbox).confirm(any(), eq(site), eq(locator));
        verify(inbox, times(2)).recoverConfirmation(any(), eq(site), eq(locator));
        verifyNoMoreInteractions(inbox);
    }
}
