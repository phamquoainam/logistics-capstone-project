package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierClosings;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Desk;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Totals;
import com.elogistic.backend.workflow.internal.CashierClosingWorkflow;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import com.elogistic.backend.workflow.internal.web.CashierJournalHttp.Binding;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.cashier-closing-enabled", havingValue = "true")
public final class CashierClosingHttp {
    private static final String PATH = "/api/v1/finance-operations/sites/{stationId}/remittances/closing/";
    private static final Set<String> COMMAND = Set.of("desk", "fingerprint", "confirmed");
    private final StaffRequestContext requests;
    private final CashierClosingWorkflow workflow;
    private final CashierClosings finance;
    private final String origin;

    public CashierClosingHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                              CashierClosingWorkflow workflow, CashierClosings finance, Environment env) {
        origin = CashierJournalHttp.financeOrigin(env);
        this.requests = requests;
        this.workflow = workflow;
        this.finance = finance;
    }

    record Preview(Binding desk, Totals totals, String fingerprint,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
                   java.util.List<CashierClosings.Waiting> pending) {
        @Override public String toString() { return "ClosingPreview[redacted]"; }
    }

    private static Desk desk(UUID station, JsonNode input) {
        var binding = CashierJournalHttp.binding(input);
        if (binding == null) throw invalid();
        try {
            var desk = new Desk(station, binding.shift(), binding.assignment(),
                    Instant.parse(binding.start()), Instant.parse(binding.end()));
            if (!desk.start().isBefore(desk.end()) || !binding.equals(Binding.of(desk))) throw invalid();
            return desk;
        } catch (DateTimeParseException malformed) { throw invalid(); }
    }

    @PostMapping(value = PATH + "review", consumes = "application/json")
    public ResponseEntity<Preview> review(@PathVariable String stationId, HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        if (http.getHeader("Idempotency-Key") != null) throw invalid();
        var station = uuid(stationId);
        var before = desk(station, body(http, Set.of("desk")).get("desk"));
        var preview = workflow.review(session.encodedAccess(), session.requestId(), station,
                (actor, access) -> {
                    var result = finance.review(access, actor, before);
                    var seen = new java.util.HashSet<UUID>();
                    long total = 0;
                    for (var line : result.pending()) {
                        if (line.collectionId() == null || line.collectionId().equals(new UUID(0,0))
                                || !seen.add(line.collectionId()) || line.holder() == null || line.dueVnd() <= 0)
                            throw problem(503, "SOURCE_UNAVAILABLE");
                        total = Math.addExact(total,line.dueVnd());
                    }
                    if (!before.equals(result.desk()) || result.totals().pending() != seen.size()
                            || result.totals().pendingVnd() != total || !result.fingerprint().matches("[0-9a-f]{64}"))
                        throw problem(503, "SOURCE_UNAVAILABLE");
                    return new Preview(Binding.of(before), CashierJournalHttp.checked(result.totals()),
                            result.fingerprint(), result.pending());
                });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(preview);
    }

    @PostMapping(value = PATH + "confirm", consumes = "application/json")
    public ResponseEntity<Binding> confirm(@PathVariable String stationId, HttpServletRequest http) {
        return handle(uuid(stationId), http, true);
    }

    @PostMapping(value = PATH + "receipt", consumes = "application/json")
    public ResponseEntity<Binding> receipt(@PathVariable String stationId, HttpServletRequest http) {
        return handle(uuid(stationId), http, false);
    }

    private ResponseEntity<Binding> handle(UUID station, HttpServletRequest http, boolean write) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var key = key(http);
        var input = body(http, COMMAND);
        var before = desk(station, input.get("desk"));
        var fingerprint = text(input.get("fingerprint"));
        if (!input.get("confirmed").isBoolean() || !input.get("confirmed").booleanValue()
                || !fingerprint.matches("[0-9a-f]{64}")) throw invalid();
        RemittanceWorkflow.Work<Binding> work = (actor, access) -> {
            var actual = write ? finance.confirm(access, actor, before, key, fingerprint)
                    : finance.receipt(access, actor, before, key, fingerprint);
            if (actual == null || !station.equals(actual.stationId()) || !before.assignment().equals(actual.assignment())
                    || !before.shift().id().equals(actual.shift().id())
                    || Math.incrementExact(before.shift().version()) != actual.shift().version()
                    || !before.start().equals(actual.start()) || !before.end().equals(actual.end()))
                throw problem(503, "SOURCE_UNAVAILABLE");
            return Binding.of(actual);
        };
        var recorded = write ? workflow.confirm(session.encodedAccess(), session.requestId(), station, key, work)
                : workflow.receipt(session.encodedAccess(), session.requestId(), station, key, work);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(recorded);
    }

    private static RuntimeException invalid() { return problem(400, "VALIDATION_FAILED"); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> error(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
