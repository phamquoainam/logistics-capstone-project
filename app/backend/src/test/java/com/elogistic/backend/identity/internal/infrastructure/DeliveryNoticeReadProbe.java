package com.elogistic.backend.identity.internal.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Only the isolated delivery read host. Observe one Java POST at a time, after
 * Browser closes. No new headers, authentication, database reads or retries. */
final class DeliveryNoticeReadProbe extends OncePerRequestFilter implements Ordered {
    private final AtomicReference<Watch> armed = new AtomicReference<>();
    @Override public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

    enum Phase {
        NO_SAMPLE, OTHER, CUSTOMER_GUARD, CUSTOMER_ADMISSION, BROWSER_CSRF,
        POPULATION_LOCK, MERCHANT_SCOPE, NOTICE_READ;

        static Phase classify(StackTraceElement[] trace) {
            for (var frame : trace) {
                if (!frame.getClassName().startsWith("com.elogistic.backend.")) continue;
                String name = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1);
                if (name.equals("JdbcIdentityGrantStore") && frame.getMethodName().equals("lockPopulation")) return POPULATION_LOCK;
                if (name.equals("JdbcIdentityBrowserState")) return BROWSER_CSRF;
                if (name.equals("JdbcBusinessWorkspaces")) return MERCHANT_SCOPE;
                if (name.equals("JdbcShipmentNotices") && frame.getMethodName().equals("markRead")) return NOTICE_READ;
                if (name.equals("CustomerAdmissions")) return CUSTOMER_ADMISSION;
                if (name.equals("ProductionCustomerGuard")) return CUSTOMER_GUARD;
            }
            return OTHER;
        }
    }

    static final class Watch {
        private final String path;
        private Thread worker;
        private boolean started;
        private String requestId;
        private boolean mapped;
        private Phase sample = Phase.NO_SAMPLE;
        Watch(String path) { this.path = path; }

        synchronized boolean begin(HttpServletRequest request) {
            if (started || !"POST".equals(request.getMethod()) || !path.equals(request.getRequestURI())) return false;
            started = true;
            worker = Thread.currentThread();
            return true;
        }

        synchronized void sampleSlowRequest() {
            // Never inspect a pooled thread after it has left this exact request.
            if (worker != null) sample = Phase.classify(worker.getStackTrace());
        }

        synchronized void finish(HttpServletRequest request, HttpServletResponse response) {
            worker = null;
            requestId = response.getHeader("X-Request-Id");
            mapped = request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) != null;
        }

        synchronized Map<String, String> report(String expected) {
            if (expected == null || expected.isBlank() || !expected.equals(requestId)) {
                return Map.of("dispatch", "UNVERIFIED", "sample", Phase.NO_SAMPLE.name());
            }
            return Map.of("dispatch", mapped ? "MVC_HANDLER_MAPPED" : "NO_MVC_HANDLER_OBSERVED", "sample", sample.name());
        }
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        Watch watch = armed.get();
        if (watch == null || !watch.begin(request)) {
            chain.doFilter(request, response);
            return;
        }
        try {
            try {
                CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(watch::sampleSlowRequest);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // The observation must never replace or suppress an actual POST.
            }
            chain.doFilter(request, response);
        } finally {
            watch.finish(request, response);
        }
    }

    @FunctionalInterface interface Post { HttpResponse<String> call() throws Exception; }
    record Observation(HttpResponse<String> response, long elapsedMillis, Map<String, String> report) {
        @Override public String toString() { return "NoticeObservation[" + response.statusCode() + "]"; }

        HttpResponse<String> requireSuccess(Path directory, int attempt) throws IOException {
            if (response.statusCode() != 200) {
                var result = Map.of("attempt", attempt, "status", response.statusCode(), "elapsedMillis", elapsedMillis,
                    "dispatch", report.get("dispatch"), "sampleAfterOneSecond", report.get("sample"));
                Files.write(directory.resolve("post-browser-notice-failure-private.json"),
                    JsonMapper.builder().build().writeValueAsBytes(result), StandardOpenOption.CREATE_NEW);
            }
            assertEquals(200, response.statusCode(), "Post-browser shipment notice read " + attempt);
            return response;
        }
    }

    Observation observe(String path, Post post) throws Exception {
        Watch watch = new Watch(path);
        if (!armed.compareAndSet(null, watch)) throw new IllegalStateException("Notice observation already active");
        long start = System.nanoTime();
        try {
            var response = post.call();
            return new Observation(response, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                watch.report(response.headers().firstValue("X-Request-Id").orElse(null)));
        } finally {
            armed.compareAndSet(watch, null);
        }
    }
}
