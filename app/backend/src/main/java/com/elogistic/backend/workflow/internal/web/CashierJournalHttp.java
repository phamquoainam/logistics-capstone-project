package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.finance.api.CashierRemittanceReads.*;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CourierRemittanceReceiptHttp.mobileAmount;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** The FINANCE guard verifies the session and browser proof. There is no Charges admission here. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.cashier-journal-enabled", havingValue = "true")
public final class CashierJournalHttp {
    private final StaffRequestContext requests;
    private final RemittanceWorkflow workflow;
    private final CashierRemittanceReads reads;
    private final String origin;

    public CashierJournalHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            RemittanceWorkflow workflow, CashierRemittanceReads reads, Environment env) {
        this.origin = financeOrigin(env);
        this.requests = requests;
        this.workflow = workflow;
        this.reads = reads;
    }

    record Binding(Reference shift, Reference assignment, String start, String end) {
        static Binding of(Desk desk) {
            mobileAmount(desk.shift().version());
            mobileAmount(desk.assignment().version());
            return new Binding(desk.shift(), desk.assignment(), desk.start().toString(), desk.end().toString());
        }
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Row(UUID requestId, String recordedAt, UUID courierId, int collections,
               long dueVnd, long declaredVnd, Result count) {}
    record Result(UUID receiptId, String recordedAt, long countedVnd, long acceptedVnd,
                  long outstandingVnd, long excessVnd, int discrepancies) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Journal(Binding desk, Totals totals, List<Row> requests, UUID nextAfter) {
        @Override public String toString() { return "Journal[redacted]"; }
    }

    @PostMapping(value = "/api/v1/finance-operations/sites/{stationId}/remittances/journal", consumes = "application/json")
    public ResponseEntity<Journal> journal(@PathVariable String stationId, HttpServletRequest http) {
        var session = admit(requests, origin, http);
        if (http.getHeader("Idempotency-Key") != null) throw problem(400, "VALIDATION_FAILED");
        var station = uuid(stationId);
        var input = body(http, Set.of("desk", "courier", "filter", "after", "limit"));
        var limit = integer(input.get("limit"));
        var after = optional(input.get("after"));
        var courier = optional(input.get("courier"));
        var expected = binding(input.get("desk"));
        if (limit > 25 || (after.isPresent() && expected == null)) throw problem(400, "VALIDATION_FAILED");
        Filter filter;
        try { filter = Filter.valueOf(text(input.get("filter"))); }
        catch (IllegalArgumentException invalid) { throw problem(400, "VALIDATION_FAILED"); }

        var journal = workflow.cashier(session.encodedAccess(), session.requestId(), station,
                RemittanceAccess.Action.CASHIER_HISTORY, (actor, access) -> {
                    var current = reads.current(access, actor, station);
                    // Never use caller-provided references to locate a shift.
                    var actual = Binding.of(current);
                    if (!station.equals(current.stationId()) || expected != null && !actual.equals(expected))
                        throw problem(503, "SOURCE_UNAVAILABLE");
                    var page = reads.list(access, actor, current, courier, filter, after, (int) limit);
                    if (!current.equals(page.desk())) throw problem(503, "SOURCE_UNAVAILABLE");
                    return project(actor, page, actual, courier, filter, after, (int) limit);
                });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(journal);
    }

    static String financeOrigin(Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(env.getProperty("identity.finance-charges.environment"))
                || !"true".equals(env.getProperty("identity.finance-charges.enabled"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("CASHIER_JOURNAL_UNAVAILABLE");
        var origin = env.getRequiredProperty("customer.security.origin");
        if (!origin.startsWith("https://")) throw new IllegalStateException("CASHIER_JOURNAL_UNAVAILABLE");
        return origin;
    }

    static StaffRequestContext.Request admit(StaffRequestContext requests, String origin, HttpServletRequest http) {
        if (!http.isSecure() || !origin.equals(single(http, "Origin"))
                || single(http, "X-CSRF-Token").isBlank()) throw new SecurityException();
        if (http.getQueryString() != null)
            throw problem(400, "VALIDATION_FAILED");
        var session = requests.current();
        if (!single(http, "Authorization").equals("Bearer " + session.encodedAccess())) throw new SecurityException();
        return session;
    }

    private static String single(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        if (values.size() != 1) throw new SecurityException();
        return values.getFirst();
    }

    private static Optional<UUID> optional(JsonNode id) {
        return id.isNull() ? Optional.empty() : Optional.of(uuid(text(id)));
    }

    static Binding binding(JsonNode node) {
        if (node.isNull()) return null;
        if (!node.isObject() || !node.propertyNames().equals(Set.of("shift", "assignment", "start", "end")))
            throw problem(400, "VALIDATION_FAILED");
        return new Binding(reference(node.get("shift")), reference(node.get("assignment")),
                text(node.get("start")), text(node.get("end")));
    }

    private static Reference reference(JsonNode node) {
        if (!node.isObject() || !node.propertyNames().equals(Set.of("id", "version")))
            throw problem(400, "VALIDATION_FAILED");
        return new Reference(uuid(text(node.get("id"))), integer(node.get("version")));
    }

    private static Journal project(UUID cashier, Page page, Binding desk, Optional<UUID> courier,
                                   Filter filter, Optional<UUID> after, int limit) {
        var rows = new ArrayList<Row>();
        var ids = new HashSet<UUID>();
        after.ifPresent(ids::add);
        for (var r : page.requests()) {
            var state = r.count().map(c -> c.discrepancies() == 0 ? Filter.MATCHED : Filter.DISCREPANCY)
                    .orElse(Filter.PENDING);
            if (rows.size() >= limit || !ids.add(r.requestId()) || cashier.equals(r.courierId())
                    || !courier.orElse(r.courierId()).equals(r.courierId()) || filter != Filter.ALL && filter != state)
                throw problem(503, "SOURCE_UNAVAILABLE");
            var result = r.count().map(c -> new Result(c.receiptId(), c.recordedAt().toString(),
                    mobileAmount(c.countedVnd()), mobileAmount(c.acceptedVnd()), mobileAmount(c.outstandingVnd()),
                    mobileAmount(c.excessVnd()), c.discrepancies())).orElse(null);
            rows.add(new Row(r.requestId(), r.recordedAt().toString(), r.courierId(), r.collections(),
                    mobileAmount(r.dueVnd()), mobileAmount(r.declaredVnd()), result));
        }
        var next = page.nextAfter().orElse(null);
        if (next != null && (rows.size() != limit || !next.equals(rows.getLast().requestId())))
            throw problem(503, "SOURCE_UNAVAILABLE");
        return new Journal(desk, checked(page.totals()), rows, next);
    }

    static Totals checked(Totals t) {
        for (long value : new long[]{t.dueVnd(), t.declaredVnd(), t.pendingVnd(), t.countedVnd(),
                t.acceptedVnd(), t.shortageVnd(), t.excessVnd()}) mobileAmount(value);
        return t;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
