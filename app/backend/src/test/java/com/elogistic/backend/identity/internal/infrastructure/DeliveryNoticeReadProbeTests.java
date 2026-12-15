package com.elogistic.backend.identity.internal.infrastructure;

import java.io.IOException;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryNoticeReadProbeTests {
    private static final String PATH = "/api/v1/customer/shipment-notices/private-id/read";
    private final DeliveryNoticeReadProbe probe = new DeliveryNoticeReadProbe();
    @TempDir Path directory;

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> reply(int status, String requestId) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("X-Request-Id", List.of(requestId)), (k,v) -> true));
        return response;
    }

    @Test void failedReplayReportsOnlyTheMatchingAttemptWithoutBodyOrRetry() throws Exception {
        var calls = new AtomicInteger();
        var outcome = directory.resolve("post-browser-notice-failure-private.json");
        var success = reply(200, "first");
        var failed = reply(503, "second");
        DeliveryNoticeReadProbe.Post post = () -> {
            boolean first = calls.incrementAndGet() == 1;
            var request = new MockHttpServletRequest("POST", PATH);
            var response = new MockHttpServletResponse();
            probe.doFilter(request, response, (req, res) -> {
                response.setHeader("X-Request-Id", first ? "first" : "second");
                if (first) req.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, "private-handler");
            });
            return first ? success : failed;
        };
        var first = probe.observe(PATH, post);
        assertEquals("MVC_HANDLER_MAPPED", first.report().get("dispatch"));
        assertSame(success, first.requireSuccess(directory, 1));
        assertFalse(Files.exists(outcome));
        var second = probe.observe(PATH, post);
        assertThrows(AssertionError.class, () -> second.requireSuccess(directory, 2));
        assertEquals(2, calls.get());
        verify(failed, never()).body();
        var report = JsonMapper.builder().build().readTree(Files.readAllBytes(outcome));
        assertEquals(java.util.Set.of("status", "attempt", "elapsedMillis", "dispatch", "sampleAfterOneSecond"), report.propertyNames());
        assertEquals(503, report.get("status").asInt());
        assertEquals(2, report.get("attempt").asInt());
        var existing = Files.readAllBytes(outcome);
        var later = new DeliveryNoticeReadProbe.Observation(reply(409, "next"), 7, second.report());
        for (var output : List.of(directory, directory.resolve("missing"))) {
            var failure = assertThrows(org.opentest4j.AssertionFailedError.class, () -> later.requireSuccess(output, 3));
            assertEquals(409, failure.getActual().getValue());
            assertFalse(failure.getMessage().contains("private"));
        }
        assertArrayEquals(existing, Files.readAllBytes(outcome));
        assertEquals(2, calls.get());
        assertEquals("NO_MVC_HANDLER_OBSERVED", report.get("dispatch").asString());
        assertFalse(report.toString().contains("private"));
    }

    @Test void wrongRequestOrTransportFailureCannotCarryAnEarlierObservationForward() throws Exception {
        var dropped = new IOException("private failure");
        assertSame(dropped, assertThrows(IOException.class, () -> probe.observe(PATH, () -> {throw dropped;})));
        var mismatch = probe.observe(PATH, () -> {
            probe.doFilter(new MockHttpServletRequest("POST", PATH), new MockHttpServletResponse(),
                (req, res) -> ((MockHttpServletResponse) res).setHeader("X-Request-Id", "other"));
            return reply(503, "original");
        });
        assertEquals(Map.of("dispatch", "UNVERIFIED", "sample", "NO_SAMPLE"), mismatch.report());
        DeliveryNoticeReadProbe.Watch watch = new DeliveryNoticeReadProbe.Watch(PATH);
        assertFalse(watch.begin(new MockHttpServletRequest("GET", PATH)));
        assertFalse(watch.begin(new MockHttpServletRequest("POST", PATH + "/other")));
        var matched = new MockHttpServletRequest("POST", PATH);
        assertTrue(watch.begin(matched));
        assertFalse(watch.begin(matched));
        var response = new MockHttpServletResponse();
        response.setHeader("X-Request-Id", "actual");
        watch.finish(matched, response);
        watch.sampleSlowRequest();
        assertEquals("NO_SAMPLE", watch.report("actual").get("sample"));
    }

    @Test void sampleDistinguishesPopulationFromBusinessAndNoticeWorkWithoutInferringCause() {
        String prefix = "com.elogistic.backend.";
        var population = new StackTraceElement(prefix + "identity.internal.infrastructure.JdbcIdentityGrantStore", "lockPopulation", null, 0);
        var guard = new StackTraceElement(prefix + "identity.internal.web.ProductionCustomerGuard", "doFilterInternal", null, 0);
        var scope = new StackTraceElement(prefix + "merchant.internal.infrastructure.JdbcBusinessWorkspaces", "lock", null, 0);
        var read = new StackTraceElement(prefix + "notifications.internal.infrastructure.JdbcShipmentNotices", "markRead", null, 0);
        var unknown = new StackTraceElement("external.JdbcShipmentNotices", "markRead", null, 0);
        assertEquals("POPULATION_LOCK", phase(population, guard));
        assertEquals("MERCHANT_SCOPE", phase(scope, guard));
        assertEquals("NOTICE_READ", phase(read, scope, guard));
        assertEquals("CUSTOMER_GUARD", phase(guard));
        assertEquals("OTHER", phase(unknown));
    }

    @Test void onlyBrowserMeServiceFailureIsObservedWithoutIdentifiersAndNeverReplayed() throws Exception {
        String me = "/api/v1/customer-auth/me";
        Path outcome = directory.resolve("browser-me-failure-private.json");
        AtomicInteger calls = new AtomicInteger();
        respond("GET", me, 503, calls);
        probe.observeBrowser(directory, () -> {
            respond("POST", me, 503, calls);
            respond("GET", me + "/other", 503, calls);
            respond("GET", me, 401, calls);
            respond("GET", me, 200, calls);
            assertFalse(Files.exists(outcome));
            respond("GET", me, 503, calls);
        });
        var report = JsonMapper.builder().build().readTree(Files.readAllBytes(outcome));
        assertEquals(java.util.Set.of("status", "elapsedMillis", "dispatch", "sampleAfterOneSecond"), report.propertyNames());
        assertEquals(503, report.get("status").asInt());
        assertEquals("NO_MVC_HANDLER_OBSERVED", report.get("dispatch").asString());
        assertFalse(report.toString().contains("private"));
        assertEquals(6, calls.get());
        for (String stage : List.of("login", "csrf", "refresh")) {
            String method = stage.equals("csrf") ? "GET" : "POST";
            String uri = "/api/v1/customer-auth/" + stage;
            Path observation = directory.resolve("browser-" + stage + "-failure-private.json");
            var count = new AtomicInteger();
            respond(method, uri, 503, count);
            probe.observeBrowser(directory, () -> {
                respond(method.equals("GET") ? "POST" : "GET", uri, 503, count);
                respond(method, uri + "/other", 503, count);
                respond(method, uri, 401, count);
                respond(method, uri, 200, count);
                assertFalse(Files.exists(observation));
                respond(method, uri, 503, count);
            });
            assertEquals(6, count.get());
            var failure = JsonMapper.builder().build().readTree(Files.readAllBytes(observation));
            assertEquals(report.propertyNames(), failure.propertyNames());
            assertEquals(503, failure.get("status").asInt());
            assertFalse(failure.toString().contains("private"));
        }
    }

    @Test void browserFailureSurvivesMissingDiagnosticDirectoryAndDisarmsObservation() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        var failure = new IOException("private failure");
        assertSame(failure, assertThrows(IOException.class, () ->
            probe.observeBrowser(directory.resolve("absent"), () -> {
                respond("GET", "/api/v1/customer-auth/me", 503, calls);
                throw failure;
            })));
        probe.observeBrowser(directory, () -> {});
        assertEquals(1, calls.get());
        assertFalse(Files.exists(directory.resolve("browser-me-failure-private.json")));
    }

    private void respond(String method, String path, int status, AtomicInteger calls) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        var response = new MockHttpServletResponse();
        probe.doFilter(request, response, (req, res) -> {
            calls.incrementAndGet();
            response.setHeader("X-Request-Id", "private-request");
            response.setStatus(status);
        });
        assertEquals(status, response.getStatus());
    }

    private static String phase(StackTraceElement... frames) {
        return DeliveryNoticeReadProbe.Phase.classify(frames).name();
    }
}
