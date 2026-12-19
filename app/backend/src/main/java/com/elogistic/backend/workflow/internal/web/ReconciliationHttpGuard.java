package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;

/** Same TEST boundary and original authenticated FINANCE request for R24 reads and writes. */
final class ReconciliationHttpGuard {
    private final StaffRequestContext requests;
    private final String origin;

    ReconciliationHttpGuard(StaffRequestContext requests, Environment env) {
        this.requests = Objects.requireNonNull(requests);
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(env.getProperty("identity.finance-charges.environment"))
                || !"true".equals(env.getProperty("identity.finance-charges.enabled"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("RECONCILIATION_DISABLED");
        origin = env.getRequiredProperty("customer.security.origin");
        if (!origin.startsWith("https://")) throw new IllegalStateException("RECONCILIATION_DISABLED");
    }

    StaffRequestContext.Request authenticate(HttpServletRequest http) {
        if (!http.isSecure() || !origin.equals(required(http, "Origin"))) throw new SecurityException();
        required(http, "X-CSRF-Token");
        return bearer(requests,http);
    }

    static StaffRequestContext.Request bearer(StaffRequestContext requests, HttpServletRequest http) {
        if (!http.isSecure()) throw new SecurityException();
        var session = requests.current();
        if (session == null || session.requestId() == null || session.encodedAccess() == null
                || session.encodedAccess().isBlank()
                || !required(http, "Authorization").equals("Bearer " + session.encodedAccess()))
            throw new SecurityException();
        return session;
    }

    static LocalDate date(tools.jackson.databind.JsonNode input) {
        var date = NetworkInput.string(input,"businessDate",10);
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || date.startsWith("0000-")) throw NetworkInput.invalid();
        try { return LocalDate.parse(date); }
        catch (DateTimeParseException invalid) { throw NetworkInput.invalid(); }
    }

    static long positive(tools.jackson.databind.JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) throw NetworkInput.invalid();
        return value.longValue();
    }

    private static String required(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        if (values.size() != 1 || values.getFirst().isBlank()) throw new SecurityException();
        return values.getFirst();
    }

    static ResponseEntity<Map<String,String>> failure(Exception failure, String unavailable) {
        if (failure instanceof NetworkInput.Problem problem && problem.status == 400)
            return response(400).body(Map.of("code","VALIDATION_FAILED"));
        if (failure instanceof SecurityException)
            return response(403).body(Map.of("code","ACCESS_DENIED"));
        return response(503).body(Map.of("code",unavailable));
    }

    static ResponseEntity.BodyBuilder response(int status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer");
    }
}
