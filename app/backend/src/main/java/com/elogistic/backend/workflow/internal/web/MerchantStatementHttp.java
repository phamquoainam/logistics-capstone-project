package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** The customer guard verifies the session, exact origin and CSRF token for read-only POSTs. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.merchant-statements.enabled", havingValue = "true")
@RequestMapping("/api/v1/customer/organizations/{organizationId}/cod-statements")
public final class MerchantStatementHttp {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final BusinessPreparationHttp admission;
    private final MerchantStatementReads finance;
    private final String origin;

    public MerchantStatementHttp(BusinessPreparationHttp admission, MerchantStatementReads finance,
            @Value("${identity.security.origin}") String origin,
            @Value("${shipping.pilot.environment:DISABLED}") String environment,
            @Value("${customer.rollout:DISABLED}") String rollout) {
        if (!"TEST".equals(environment) || !"SANDBOX".equals(rollout) || !origin.startsWith("https://"))
            throw new IllegalStateException("STATEMENT_TEST_ONLY");
        this.admission = java.util.Objects.requireNonNull(admission);
        this.finance = java.util.Objects.requireNonNull(finance);
        this.origin = origin;
    }

    record Summary(UUID organization, UUID settlement, LocalDate businessDate,
                   String grossVnd, String deductionsVnd, String netVnd, MerchantCodStatement.Payment payment) {
        static Summary from(MerchantCodStatement row) {
            return new Summary(row.organization(), row.settlement(), row.businessDate(), Long.toString(row.grossVnd()),
                    Long.toString(row.deductionsVnd()), Long.toString(row.netVnd()), row.payment());
        }
        @Override public String toString() { return "StatementSummary[redacted]"; }
    }

    record Item(UUID reference, String amountVnd) {
        @Override public String toString() { return "StatementItem[redacted]"; }
    }

    record Detail(Summary summary, List<Item> shipments, List<Item> deductions) {
        static Detail from(MerchantCodStatement row) {
            return new Detail(Summary.from(row),
                    row.shipments().stream().map(s -> new Item(s.shipment(), Long.toString(s.amountVnd()))).toList(),
                    row.deductions().stream().map(d -> new Item(d.charge(), Long.toString(d.amountVnd()))).toList());
        }
    }

    @PostMapping(path = "/list", consumes = "application/json", produces = "application/json")
    public ResponseEntity<List<Summary>> list(@PathVariable String organizationId, HttpServletRequest request) {
        var organization = BusinessPreparationHttp.uuid(organizationId);
        var date = businessDate(request);
        var found = lookup(organizationId, organization, access -> finance.onDate(access, date));
        if (found.isPresent() && !found.get().businessDate().equals(date)) throw missing();
        return response(found.map(row -> List.of(Summary.from(row))).orElseGet(List::of));
    }

    @PostMapping(path = "/detail", consumes = "application/json", produces = "application/json")
    public ResponseEntity<Detail> detail(@PathVariable String organizationId, HttpServletRequest request) {
        var organization = BusinessPreparationHttp.uuid(organizationId);
        var settlement = BusinessPreparationHttp.uuid(selector(request, "settlementId"));
        var found = lookup(organizationId, organization, access -> finance.detail(access, settlement));
        return response(Detail.from(found.filter(row -> row.settlement().equals(settlement))
                .orElseThrow(MerchantStatementHttp::missing)));
    }

    @PostMapping(path = "/shipment", consumes = "application/json", produces = "application/json")
    public ResponseEntity<MerchantStatementReads.Progress> shipment(@PathVariable String organizationId, HttpServletRequest request) {
        var organization = BusinessPreparationHttp.uuid(organizationId);
        var shipment = BusinessPreparationHttp.uuid(selector(request, "shipment"));
        try {
            return response(admission.execute(organizationId, actor ->
                    MerchantStatementRead.shipment(actor.scope(), organization, shipment, finance)
                        .orElseThrow(MerchantStatementHttp::missing)));
        } catch (SecurityException denied) { throw missing(); }
        catch (CustomerProfileHttp.HttpProblem error) {
            if (error.status == 404) throw missing();
            throw error;
        } catch (IllegalStateException | org.springframework.dao.DataAccessException unavailable) {
            throw problem(503, "STATEMENT_UNAVAILABLE");
        }
    }

    private Optional<MerchantCodStatement> lookup(String path, UUID organization,
            Function<MerchantStatementReads.Access, Optional<MerchantCodStatement>> query) {
        try {
            return admission.execute(path, actor -> MerchantStatementRead.lookup(actor.scope(), organization, query));
        } catch (SecurityException denied) { throw missing(); }
        catch (CustomerProfileHttp.HttpProblem error) {
            if (error.status == 404) throw missing();
            throw error;
        }
    }

    @PostMapping(path = "/history", consumes = "application/json", produces = "application/json")
    public ResponseEntity<MerchantStatementReads.History> history(@PathVariable String organizationId, HttpServletRequest request) {
        var organization = BusinessPreparationHttp.uuid(organizationId);
        int page = page(request);
        try {
            return response(admission.execute(organizationId, actor ->
                    MerchantStatementRead.history(actor.scope(), organization, page, finance)));
        } catch (SecurityException denied) { throw missing(); }
        catch (CustomerProfileHttp.HttpProblem error) {
            if (error.status == 404) throw missing();
            throw error;
        }
    }

    LocalDate businessDate(HttpServletRequest request) {
        var input = selector(request, "businessDate");
        try {
            var date = LocalDate.parse(input);
            if (date.getYear() < 1 || date.getYear() > 9999 || !date.toString().equals(input)) throw invalid();
            return date;
        } catch (java.time.DateTimeException badDate) { throw invalid(); }
    }

    int page(HttpServletRequest request) {
        var input = selector(request, "page");
        if (!input.matches("0|[1-9][0-9]{0,5}")) throw invalid();
        return Integer.parseInt(input);
    }

    String selector(HttpServletRequest request, String key) {
        if (!request.isSecure() || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin)))
            throw problem(403, "ORIGIN_REJECTED");
        if (request.getQueryString() != null || request.getHeader("Content-Encoding") != null
                || request.getHeader("Idempotency-Key") != null || request.getContentLengthLong() > 512) throw invalid();
        byte[] bytes = null;
        try {
            bytes = request.getInputStream().readNBytes(513);
            if (bytes.length > 512) throw invalid();
            var body = JSON.readTree(bytes);
            if (!body.isObject() || body.size() != 1 || !body.has(key) || !body.get(key).isString())
                throw invalid();
            return body.get(key).asString();
        } catch (Exception badRequest) { throw invalid(); }
        finally { if (bytes != null) Arrays.fill(bytes, (byte) 0); }
    }

    static <T> ResponseEntity<T> response(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
    private static CustomerProfileHttp.HttpProblem invalid() { return problem(400, "VALIDATION_FAILED"); }
    static CustomerProfileHttp.HttpProblem missing() { return problem(404, "RESOURCE_NOT_FOUND"); }
}
