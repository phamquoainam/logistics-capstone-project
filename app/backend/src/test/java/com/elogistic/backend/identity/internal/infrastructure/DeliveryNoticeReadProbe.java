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

/** Isolated delivery read host only. Observe Browser sign-in and session reads and subsequent
 * Java notice POSTs without adding headers, authentication, database reads or retries. */
final class DeliveryNoticeReadProbe extends OncePerRequestFilter implements Ordered {
    // File names come only from this closed list. Never persist headers, bodies or request paths.
    private enum BrowserOperation {
        CSRF("GET", "csrf"), LOGIN("POST", "login"), REFRESH("POST", "refresh"), ME("GET", "me");
        final String method;
        final String path;
        final String reportName;
        BrowserOperation(String method, String action) {
            this.method = method;
            this.path = "/api/v1/customer-auth/" + action;
            this.reportName = "browser-" + action + "-failure-private.json";
        }
        static BrowserOperation match(HttpServletRequest request) {
            for (var operation : values()) {
                if (operation.method.equals(request.getMethod()) && operation.path.equals(request.getRequestURI()))
                    return operation;
            }
            return null;
        }
    }
    private final AtomicReference<Path> browser = new AtomicReference<>();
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
        private final String method;
        private final String path;
        private Thread worker;
        private boolean started;
        private String requestId;
        private boolean mapped;
        private Phase sample = Phase.NO_SAMPLE;
        Watch(String path) { this("POST", path); }
        private Watch(String method, String path) { this.method = method; this.path = path; }

        synchronized boolean begin(HttpServletRequest request) {
            if (started || !method.equals(request.getMethod()) || !path.equals(request.getRequestURI())) return false;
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
        Path directory = browser.get();
        BrowserOperation operation = directory == null ? null : BrowserOperation.match(request);
        // Browser requests can overlap. Each read owns its worker until that same request returns.
        Watch watch = operation == null ? armed.get() : new Watch(operation.method, operation.path);
        if (watch == null || !watch.begin(request)) {
            chain.doFilter(request, response);
            return;
        }
        long start = System.nanoTime();
        try {
            try {
                CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(watch::sampleSlowRequest);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // The observation must never replace or suppress the actual request.
            }
            chain.doFilter(request, response);
        } finally {
            watch.finish(request, response);
            if (operation != null && response.getStatus() == 503) {
                writeSessionFailure(directory, operation, start, watch.report(response.getHeader("X-Request-Id")));
            }
        }
    }

    private static void writeSessionFailure(Path directory, BrowserOperation operation, long start,
            Map<String, String> report) {
        var result = Map.of("status", 503, "elapsedMillis", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
            "dispatch", report.get("dispatch"), "sampleAfterOneSecond", report.get("sample"));
        writeDiagnostic(directory, operation.reportName, result);
    }

    private static void writeDiagnostic(Path directory, String name, Map<String, ?> result) {
        try {
            Files.write(directory.resolve(name),
                JsonMapper.builder().build().writeValueAsBytes(result), StandardOpenOption.CREATE_NEW);
        } catch (IOException | RuntimeException ignored) {
            // Preserve the first observation and the original failure if the directory is unavailable.
        }
    }

    @FunctionalInterface interface Browser { void run() throws Exception; }

    void observeBrowser(Path directory, Browser run) throws Exception {
        if (!browser.compareAndSet(null, directory)) throw new IllegalStateException("Browser observation already active");
        try {
            run.run();
        } finally {
            browser.compareAndSet(directory, null);
        }
    }

    @FunctionalInterface interface Post { HttpResponse<String> call() throws Exception; }
    record Observation(HttpResponse<String> response, long elapsedMillis, Map<String, String> report) {
        @Override public String toString() { return "NoticeObservation[" + response.statusCode() + "]"; }

        HttpResponse<String> requireSuccess(Path directory, int attempt) {
            if (response.statusCode() != 200) {
                var result = Map.of("attempt", attempt, "status", response.statusCode(), "elapsedMillis", elapsedMillis,
                    "dispatch", report.get("dispatch"), "sampleAfterOneSecond", report.get("sample"));
                writeDiagnostic(directory, "post-browser-notice-failure-private.json", result);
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
