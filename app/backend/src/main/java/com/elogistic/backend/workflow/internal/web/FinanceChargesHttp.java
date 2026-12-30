package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.FinanceChargeReads;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import com.elogistic.backend.workflow.internal.FinanceChargeQueries;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** GET-only owner transport; the native Finance filter and admission remain mandatory. */
@RestController @Profile("customer")
@ConditionalOnProperty(name = "identity.finance-charges.enabled", havingValue = "true")
public final class FinanceChargesHttp {
    private final FinanceChargeQueries queries;
    private final String origin;
    public FinanceChargesHttp(FinanceChargeQueries queries, @Value("${customer.security.origin}") String origin) {
        this.queries = queries; this.origin = origin;
    }
    private void boundary(HttpServletRequest request, Set<String> keys) {
        var origins = Collections.list(request.getHeaders("Origin"));
        if (!request.isSecure() || origins.size() > 1 || !origins.isEmpty() && !origin.equals(origins.getFirst())) throw new Rejected(403,"ORIGIN_REJECTED");
        if (!"GET".equals(request.getMethod()) || !keys.containsAll(request.getParameterMap().keySet())
                || request.getParameterMap().values().stream().anyMatch(values -> values.length != 1)) throw invalid();
        try { if (request.getInputStream().read() != -1) throw invalid(); }
        catch (java.io.IOException unavailable) { throw new Rejected(503,"SERVICE_UNAVAILABLE"); }
    }
    private static UUID uuid(String value) {
        try { UUID id = UUID.fromString(value); if (!id.toString().equals(value) || id.equals(new UUID(0,0))) throw invalid(); return id; }
        catch (IllegalArgumentException | NullPointerException malformed) { throw invalid(); }
    }
    private static Instant instant(String value) {
        if (value == null) return null;
        try { if (!value.endsWith("Z") || value.length() > 40) throw invalid(); return Instant.parse(value); }
        catch (java.time.DateTimeException malformed) { throw invalid(); }
    }
    private static int size(String value) {
        if (value == null) return 20;
        if (!value.matches("[1-9][0-9]{0,2}")) throw invalid();
        int size = Integer.parseInt(value); if (size > 100) throw invalid(); return size;
    }
    private static <T> ResponseEntity<T> result(Supplier<T> read) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff")
            .header("Referrer-Policy","no-referrer").body(read.get());
    }
    @GetMapping("/api/v1/finance-operations/charges") public ResponseEntity<FinanceChargeReads.Page> list(HttpServletRequest request) {
        boundary(request,Set.of("shipmentId","ownerType","state","from","until","size","cursor"));
        String raw = request.getParameter("shipmentId"), cursor = request.getParameter("cursor");
        if (cursor != null && !cursor.matches("[A-Za-z0-9_-]{1,512}")) throw invalid();
        var filter = new FinanceChargeReads.Filter(raw == null ? null : uuid(raw),request.getParameter("ownerType"),
            request.getParameter("state"),instant(request.getParameter("from")),instant(request.getParameter("until")),size(request.getParameter("size")));
        return result(() -> queries.list(filter,cursor));
    }
    @GetMapping("/api/v1/finance-operations/charges/{id}") public ResponseEntity<?> detail(@PathVariable String id,HttpServletRequest request) {
        boundary(request,Set.of("balance"));
        UUID target = uuid(id);
        String balance = request.getParameter("balance");
        if (balance == null) return result(() -> queries.get(target));
        if (!"current".equals(balance)) throw invalid();
        return result(() -> queries.current(target));
    }
    private static final class Rejected extends RuntimeException {
        final int status; final String code;
        Rejected(int status,String code) { super(code); this.status=status; this.code=code; }
    }
    private static Rejected invalid() { return new Rejected(400,"VALIDATION_FAILED"); }
    private ResponseEntity<Map<String,String>> error(int status,String code) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff")
            .header("Referrer-Policy","no-referrer").body(Map.of("code",code,"message","Request rejected."));
    }
    @ExceptionHandler(Rejected.class) ResponseEntity<Map<String,String>> rejected(Rejected failure) { return error(failure.status,failure.code); }
    @ExceptionHandler(FinanceChargeReads.Failure.class) ResponseEntity<Map<String,String>> finance(FinanceChargeReads.Failure failure) {
        int status=switch(failure.code()) { case VALIDATION_FAILED->400; case AUTHORITY_REQUIRED->403; case RESOURCE_NOT_FOUND->404; case CURSOR_STALE->409; case SERVICE_UNAVAILABLE->503; };
        return error(status,failure.code().name());
    }
    @ExceptionHandler(FinanceChargesAdmission.Failure.class) ResponseEntity<Map<String,String>> identity(FinanceChargesAdmission.Failure failure) {
        int status=switch(failure.code()) { case SESSION_INVALID->401; case AUTHORITY_REQUIRED->403; case RESOURCE_NOT_FOUND->404; case SERVICE_UNAVAILABLE->503; };
        return error(status,failure.code().name());
    }
    @ExceptionHandler({IllegalStateException.class,org.springframework.dao.DataAccessException.class})
    ResponseEntity<Map<String,String>> unavailable(RuntimeException ignored) { return error(503,"SERVICE_UNAVAILABLE"); }
}
