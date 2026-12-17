package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CashierCounts;
import com.elogistic.backend.finance.api.CashierCounts.*;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.CashierCountWorkflow;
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

@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.cashier-count-enabled", havingValue = "true")
public final class CashierCountHttp {
    private static final String PATH = "/api/v1/finance-operations/sites/{stationId}/remittances/count/";
    private static final Set<String> PREVIEW = Set.of("requestId","shiftId","shiftVersion",
            "shiftAssignmentId","shiftAssignmentVersion");
    private static final Set<String> COMMAND = Set.of("requestId","courierId","policyVersion","original",
            "observations","confirmed");
    private final StaffRequestContext requests;
    private final CashierCountWorkflow workflow;
    private final CashierCounts finance;
    private final String origin;

    public CashierCountHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                            CashierCountWorkflow workflow, CashierCounts finance, Environment env) {
        this.origin = CashierJournalHttp.financeOrigin(env);
        this.requests = requests;
        this.workflow = workflow;
        this.finance = finance;
    }

    @PostMapping(value = PATH + "preview", consumes = "application/json")
    public ResponseEntity<Form> preview(@PathVariable String stationId, HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        if (http.getHeader("Idempotency-Key") != null) throw invalid();
        var station = uuid(stationId);
        var input = body(http, PREVIEW);
        var request = uuid(text(input.get("requestId")));
        var shift = new Reference(uuid(text(input.get("shiftId"))), integer(input.get("shiftVersion")));
        var assignment = new Reference(uuid(text(input.get("shiftAssignmentId"))),
                integer(input.get("shiftAssignmentVersion")));
        var form = workflow.preview(session.encodedAccess(), session.requestId(), station, (actor, access, staff) -> {
            var result = finance.preview(access, staff, actor, station, request, shift, assignment);
            if (!request.equals(result.requestId()) || !shift.equals(result.original().shift())
                    || !assignment.equals(result.original().shiftAssignment())
                    || actor.equals(result.courierId())) throw unavailable();
            for (var line : result.original().items()) {
                mobileAmount(line.assignmentVersion());
                mobileAmount(line.dueVnd());
                mobileAmount(line.declaredVnd());
            }
            return result;
        });
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(form);
    }

    @PostMapping(value = PATH + "confirm", consumes = "application/json")
    public ResponseEntity<Receipt> confirm(@PathVariable String stationId, HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var station = uuid(stationId);
        var key = key(http);
        var command = parse(http);
        var receipt = workflow.confirm(session.encodedAccess(), session.requestId(), station, key,
                (actor, access, staff) -> verify(command, finance.confirm(access, staff, actor, station, key, command)));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(receipt);
    }

    @PostMapping(value = PATH + "receipt", consumes = "application/json")
    public ResponseEntity<Receipt> receipt(@PathVariable String stationId, HttpServletRequest http) {
        var session = CashierJournalHttp.admit(requests, origin, http);
        var station = uuid(stationId);
        var key = key(http);
        var command = parse(http);
        var receipt = workflow.receipt(session.encodedAccess(), session.requestId(), station, key,
                (actor, access) -> verify(command, finance.receipt(access, actor, station, key, command)));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(receipt);
    }

    private static Command parse(HttpServletRequest http) {
        var input = body(http, COMMAND);
        if (!input.get("confirmed").isBoolean() || !input.get("confirmed").booleanValue()) throw invalid();
        var original = CourierRemittanceReceiptHttp.parseOriginal(input.get("original"));
        var form = new Form(uuid(text(input.get("requestId"))), uuid(text(input.get("courierId"))),
                text(input.get("policyVersion")), original);
        var observations = input.get("observations");
        if (!observations.isArray() || observations.size() != original.items().size()) throw invalid();
        var ids = new HashSet<UUID>();
        original.items().forEach(item -> ids.add(item.collectionId()));
        var counts = new ArrayList<Observation>();
        for (var value : observations) {
            if (!value.isObject() || !value.propertyNames().equals(Set.of("collectionId","zeroConfirmed","notes"))
                    || !value.get("zeroConfirmed").isBoolean() || !value.get("notes").isArray()) throw invalid();
            var id = uuid(text(value.get("collectionId")));
            if (!ids.remove(id)) throw invalid();
            var notes = new ArrayList<Note>();
            var denominations = new HashSet<Long>();
            long total = 0;
            for (var note : value.get("notes")) {
                if (!note.isObject() || !note.propertyNames().equals(Set.of("denominationVnd","quantity"))) throw invalid();
                long unit = integer(note.get("denominationVnd")), quantity = integer(note.get("quantity"));
                if (!denominations.add(unit) || quantity > (9_007_199_254_740_991L - total) / unit) throw invalid();
                total += unit * quantity;
                notes.add(new Note(unit, quantity));
            }
            boolean zero = value.get("zeroConfirmed").booleanValue();
            if (zero != notes.isEmpty()) throw invalid();
            counts.add(new Observation(id, zero, notes));
        }
        return new Command(form, counts);
    }

    private static Receipt verify(Command command, Receipt result) {
        var form = command.form();
        if (!form.requestId().equals(result.requestId()) || result.lines().size() != form.original().items().size())
            throw unavailable();
        var amounts = new HashMap<UUID,Long>();
        for (var item : form.original().items()) amounts.put(item.collectionId(), item.declaredVnd());
        UUID receipt = null;
        for (var line : result.lines()) {
            if (!Objects.equals(amounts.remove(line.collectionId()), line.declaredVnd())) throw unavailable();
            var count = line.count().orElseThrow(CashierCountHttp::unavailable);
            if (count.receiptId() == null || count.countedAt() == null
                    || receipt != null && !receipt.equals(count.receiptId())) throw unavailable();
            receipt = count.receiptId();
            mobileAmount(count.countedVnd());
            mobileAmount(count.acceptedVnd());
            mobileAmount(count.outstandingVnd());
            mobileAmount(count.excessVnd());
        }
        return result;
    }

    private static RuntimeException invalid() { return problem(400, "VALIDATION_FAILED"); }
    private static RuntimeException unavailable() { return problem(503, "SOURCE_UNAVAILABLE"); }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> error(Exception failure) {
        if (failure instanceof IllegalArgumentException && "COD_COUNT_RECEIPT_CONFLICT".equals(failure.getMessage()))
            return CourierCodReceiptHttp.error(problem(409, "IDEMPOTENCY_CONFLICT"));
        return CourierCodReceiptHttp.error(failure);
    }
}
