package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierOpenings;
import com.elogistic.backend.finance.api.CashierOpenings.*;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierOpeningWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.cashier-opening-enabled", havingValue = "true")
public final class CashierOpeningHttp {
    private static final String PATH = "/api/v1/finance-operations/sites/{stationId}/remittances/opening/";
    private static final Set<String> COMMAND = Set.of("shiftId", "shiftVersion", "shiftAssignmentId",
            "shiftAssignmentVersion", "confirmed");
    private final StaffRequestContext requests;
    private final CashierOpeningWorkflow workflow;
    private final CashierOpenings finance;
    private final String origin;

    public CashierOpeningHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                              CashierOpeningWorkflow workflow, CashierOpenings finance, Environment env) {
        this.origin = CashierJournalHttp.financeOrigin(env);
        this.requests = requests;
        this.workflow = workflow;
        this.finance = finance;
    }

    @PostMapping(value = PATH + "current", consumes = "application/json")
    public ResponseEntity<Desk> current(@PathVariable String stationId, HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var station = uuid(stationId);
        if (http.getHeader("Idempotency-Key") != null) throw invalid();
        body(http, Set.of());
        var desk = workflow.current(session.encodedAccess(), session.requestId(), station,
                (actor, proof) -> finance.current(proof, actor, station));
        if (desk == null || desk.shift() == null || desk.assignment() == null || !desk.start().isBefore(desk.end()))
            throw problem(503, "SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(desk);
    }

    @PostMapping(value = PATH + "confirm", consumes = "application/json")
    public ResponseEntity<Receipt> confirm(@PathVariable String stationId, HttpServletRequest http) {
        return handle(uuid(stationId), http, true);
    }

    @PostMapping(value = PATH + "receipt", consumes = "application/json")
    public ResponseEntity<Receipt> receipt(@PathVariable String stationId, HttpServletRequest http) {
        return handle(uuid(stationId), http, false);
    }

    private ResponseEntity<Receipt> handle(UUID station, HttpServletRequest http, boolean write) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var key = key(http);
        var input = body(http, COMMAND);
        if (!input.get("confirmed").isBoolean() || !input.get("confirmed").booleanValue()) throw invalid();
        var shift = new Reference(uuid(text(input.get("shiftId"))), integer(input.get("shiftVersion")));
        var assignment = new Reference(uuid(text(input.get("shiftAssignmentId"))),
                integer(input.get("shiftAssignmentVersion")));
        CashierOpeningWorkflow.Work<Receipt> work = (actor, proof) -> {
            var result = write ? finance.confirm(proof, actor, station, key, shift, assignment)
                    : finance.receipt(proof, actor, station, key, shift, assignment);
            if (result == null || result.recordedAt() == null || !assignment.equals(result.assignment())
                    || !shift.id().equals(result.shift().id()) || result.shift().version() != shift.version() + 1)
                throw problem(503, "SOURCE_UNAVAILABLE");
            return result;
        };
        var receipt = write ? workflow.confirm(session.encodedAccess(), session.requestId(), station, key, work)
                : workflow.receipt(session.encodedAccess(), session.requestId(), station, key, work);
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(receipt);
    }

    private static RuntimeException invalid() { return problem(400, "VALIDATION_FAILED"); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> error(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
