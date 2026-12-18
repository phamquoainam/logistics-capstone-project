package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierAssignments;
import com.elogistic.backend.finance.api.CashierAssignments.*;
import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.finance.api.CashierShiftDirectory;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierAssignmentWorkflow;
import com.elogistic.backend.workflow.internal.CashierAssignmentWorkflow.Candidate;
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
@ConditionalOnProperty(name = "shipping.pilot.cashier-assignment-enabled", havingValue = "true")
@RequestMapping(value = "/api/v1/ops/sites/{stationId}/cashier-shifts", consumes = "application/json")
public final class CashierAssignmentHttp {
    private final StaffRequestContext requests;
    private final CashierAssignmentWorkflow workflow;
    private final CashierShiftDirectory directory;
    private final CashierAssignments commands;
    private final String origin;

    public CashierAssignmentHttp(@Qualifier("operationsRequests") StaffRequestContext requests,
            CashierAssignmentWorkflow workflow, CashierShiftDirectory directory, CashierAssignments commands,
            Environment env) {
        origin = env.getRequiredProperty("customer.security.origin");
        if (!origin.startsWith("https://") || !"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(env.getProperty("identity.operations.environment"))
                || !"true".equals(env.getProperty("identity.operations.enabled"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout"))) throw unavailable();
        this.requests = requests;
        this.workflow = workflow;
        this.directory = directory;
        this.commands = commands;
    }

    private StaffRequestContext.Request reader(HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        if (http.getHeader("Idempotency-Key") != null) throw invalid();
        return session;
    }

    @PostMapping("/candidates")
    public ResponseEntity<List<Candidate>> candidates(@PathVariable String stationId, HttpServletRequest http) {
        var session = reader(http);
        body(http, Set.of());
        var people = List.copyOf(workflow.candidates(session.encodedAccess(), session.requestId(), uuid(stationId)));
        var ids = new HashSet<UUID>();
        for (var p : people) {
            if (p.accountId() == null || !ids.add(p.accountId()) || p.displayName() == null
                    || p.displayName().isBlank() || p.displayName().length() > 100
                    || p.displayName().chars().anyMatch(Character::isISOControl)) throw unavailable();
        }
        return ok(people);
    }

    @PostMapping("/list")
    public ResponseEntity<CashierShiftDirectory.Page> list(@PathVariable String stationId, HttpServletRequest http) {
        var session = reader(http);
        var station = uuid(stationId);
        var cursor = body(http, Set.of("after")).get("after");
        Optional<UUID> after = cursor.isNull() ? Optional.empty() : Optional.of(uuid(text(cursor)));
        return ok(workflow.withDirectory(session.encodedAccess(), session.requestId(), station,
                proof -> directory.list(proof, station, after)));
    }

    @PostMapping("/history")
    public ResponseEntity<List<CashierShiftDirectory.Row>> history(@PathVariable String stationId,
                                                                 HttpServletRequest http) {
        var session = reader(http);
        var station = uuid(stationId);
        var current = shift(body(http, Set.of("shiftId", "shiftVersion")));
        return ok(workflow.withDirectory(session.encodedAccess(), session.requestId(), station,
                proof -> directory.history(proof, station, current)));
    }

    @PostMapping("/confirm")
    public ResponseEntity<Receipt> confirm(@PathVariable String stationId, HttpServletRequest http) {
        return command(uuid(stationId), http, true);
    }

    @PostMapping("/receipt")
    public ResponseEntity<Receipt> receipt(@PathVariable String stationId, HttpServletRequest http) {
        return command(uuid(stationId), http, false);
    }

    private ResponseEntity<Receipt> command(UUID station, HttpServletRequest http, boolean write) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var key = key(http);
        var input = body(http, Set.of("cashierId", "confirmed", "assign", "replace"));
        if (!input.get("confirmed").isBoolean() || !input.get("confirmed").booleanValue()) throw invalid();
        var cashier = uuid(text(input.get("cashierId")));
        var plan = plan(input.get("assign"), input.get("replace"));
        var action = plan instanceof Assign ? Action.ASSIGN : Action.REASSIGN;
        return ok(workflow.withAssignment(session.encodedAccess(), session.requestId(), station, cashier, action,
                (manager, proof) -> {
                    if (manager.equals(cashier)) throw new SecurityException();
                    var result = write ? commands.confirm(proof, manager, station, cashier, key, plan)
                            : commands.receipt(proof, manager, station, cashier, key, plan);
                    if (result == null || result.recordedAt() == null || result.assignment() == null
                            || result.shift() == null) throw unavailable();
                    if (plan instanceof Replace change) {
                        if (!next(change.shift(), result.shift()) || !next(change.assignment(), result.assignment()))
                            throw unavailable();
                    } else if (result.shift().version() != 1 || result.assignment().version() != 1) throw unavailable();
                    return result;
                }));
    }

    private static boolean next(Reference previous, Reference result) {
        return previous.id().equals(result.id()) && previous.version() + 1 == result.version();
    }

    private static Command plan(JsonNode assign, JsonNode replace) {
        if (replace.isNull() && assign.isObject() && assign.propertyNames().equals(Set.of("start", "end"))) {
            var start = instant(text(assign.get("start")));
            var end = instant(text(assign.get("end")));
            if (!start.isBefore(end)) throw invalid();
            return new Assign(start, end);
        }
        if (assign.isNull() && replace.isObject() && replace.propertyNames().equals(Set.of("shiftId", "shiftVersion",
                "shiftAssignmentId", "shiftAssignmentVersion", "reason"))
                && "STAFF_CHANGE".equals(text(replace.get("reason")))) {
            return new Replace(shift(replace), new Reference(uuid(text(replace.get("shiftAssignmentId"))),
                    integer(replace.get("shiftAssignmentVersion"))), "STAFF_CHANGE");
        }
        throw invalid();
    }

    private static Instant instant(String value) {
        try {
            var instant = Instant.parse(value);
            if (!instant.toString().equals(value) || instant.getNano() != 0) throw invalid();
            return instant;
        } catch (DateTimeParseException e) { throw invalid(); }
    }

    private static Reference shift(JsonNode node) {
        return new Reference(uuid(text(node.get("shiftId"))), integer(node.get("shiftVersion")));
    }

    private static <T> ResponseEntity<T> ok(T result) {
        if (result == null) throw unavailable();
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(result);
    }
    private static RuntimeException invalid() { return problem(400, "VALIDATION_FAILED"); }
    private static RuntimeException unavailable() { return problem(503, "SOURCE_UNAVAILABLE"); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> error(Exception failure) { return CourierCodReceiptHttp.error(failure); }
}
