package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceSelections;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.Choice;
import com.elogistic.backend.finance.api.CourierRemittanceSelections.Page;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = {"shipping.pilot.courier-remittance-history-enabled",
        "shipping.pilot.courier-remittance-submission-enabled", "shipping.pilot.courier-remittance-selection-enabled"},
        havingValue = "true")
public final class CourierRemittanceSelectionHttp {
    private static final Set<String> ROOT = Set.of("shift", "after");
    private static final Set<String> SHIFT = Set.of("shiftId", "shiftVersion", "shiftAssignmentId", "shiftAssignmentVersion");
    private final StaffRequestContext requests;
    private final RemittanceWorkflow workflow;
    private final CourierRemittanceSelections selections;

    public CourierRemittanceSelectionHttp(@Qualifier("courierRequests") StaffRequestContext requests,
            RemittanceWorkflow workflow, CourierRemittanceSelections selections, Environment environment) {
        CourierRemittanceReceiptHttp.requireTest(environment);
        this.requests = requests;
        this.workflow = workflow;
        this.selections = selections;
    }

    record Shift(UUID shiftId, long shiftVersion, UUID shiftAssignmentId, long shiftAssignmentVersion,
                 String startsAt, String endsAt) {
        @Override public String toString() { return "Shift[redacted]"; }
    }

    record Result(List<Shift> shifts, List<UUID> collectionIds,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
                  UUID next) {
        @Override public String toString() { return "Result[redacted]"; }
    }

    @PostMapping(value = "/api/v1/courier/sites/{stationId}/remittances/selection", consumes = "application/json")
    public ResponseEntity<Result> select(@PathVariable String stationId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null || http.getHeader("Idempotency-Key") != null)
            throw problem(400, "VALIDATION_FAILED");
        var station = uuid(stationId);
        var input = body(http, ROOT);
        var choice = choice(input.get("shift"));
        var cursor = input.get("after");
        Optional<UUID> after = cursor.isNull() ? Optional.empty() : Optional.of(uuid(text(cursor)));
        var page = workflow.courier(request.encodedAccess(), request.requestId(), station,
                RemittanceAccess.Action.SUBMIT, (actor, access) -> selections.select(access, actor, station, choice, after));
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(result(page, choice, after));
    }

    private static Optional<Choice> choice(JsonNode value) {
        if (value.isNull()) return Optional.empty();
        if (!value.isObject() || !value.propertyNames().equals(SHIFT)) throw problem(400, "VALIDATION_FAILED");
        return Optional.of(new Choice(
                new Reference(uuid(text(value.get("shiftId"))), integer(value.get("shiftVersion"))),
                new Reference(uuid(text(value.get("shiftAssignmentId"))), integer(value.get("shiftAssignmentVersion")))));
    }

    private static Result result(Page page, Optional<Choice> choice, Optional<UUID> after) {
        if (choice.isEmpty() && !page.collectionIds().isEmpty()
                || choice.isPresent() && (page.shifts().size() != 1
                    || !choice.get().equals(page.shifts().getFirst().choice())))
            throw problem(503, "SOURCE_UNAVAILABLE");
        var shifts = page.shifts().stream().map(row -> {
            if (!row.startsAt().isBefore(row.endsAt())) throw problem(503, "SOURCE_UNAVAILABLE");
            var shift = row.choice().shift();
            var desk = row.choice().assignment();
            return new Shift(shift.id(), CourierRemittanceReceiptHttp.mobileAmount(shift.version()),
                    desk.id(), CourierRemittanceReceiptHttp.mobileAmount(desk.version()),
                    row.startsAt().toString(), row.endsAt().toString());
        }).toList();
        var ids = choice.isEmpty() ? shifts.stream().map(Shift::shiftId).toList() : page.collectionIds();
        if (ids.size() > CourierRemittanceSelections.PAGE_SIZE || ids.contains(new UUID(0, 0))
                || new HashSet<>(ids).size() != ids.size() || after.filter(ids::contains).isPresent()
                || page.next().isPresent() && (ids.size() != CourierRemittanceSelections.PAGE_SIZE
                    || !page.next().get().equals(ids.getLast())))
            throw problem(503, "SOURCE_UNAVAILABLE");
        return new Result(shifts, page.collectionIds(), page.next().orElse(null));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        return CourierCodReceiptHttp.error(failure);
    }
}
