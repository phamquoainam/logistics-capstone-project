package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Item;
import com.elogistic.backend.finance.api.CourierRemittanceHistory.Original;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.workflow.internal.RemittanceWorkflow;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

import static com.elogistic.backend.workflow.internal.web.CourierDeliveryCompletionHttp.*;
import static com.elogistic.backend.workflow.internal.web.CustomerProfileHttp.problem;

/** Isolated test host supplies the owning workflow. No submission or counting dependency. */
@RestController
@Profile("customer & identity & postgres & test & !production & !prod & !migration & !demo")
@ConditionalOnProperty(name = "shipping.pilot.courier-remittance-history-enabled", havingValue = "true")
public final class CourierRemittanceReceiptHttp {
    private static final Set<String> ORIGINAL = Set.of("shiftId", "shiftVersion", "shiftAssignmentId",
            "shiftAssignmentVersion", "items");
    private static final Set<String> LINE = Set.of("collectionId", "assignmentVersion", "dueVnd", "declaredVnd");

    private final StaffRequestContext requests;
    private final RemittanceWorkflow workflow;
    private final CourierRemittanceHistory history;

    public CourierRemittanceReceiptHttp(@Qualifier("courierRequests") StaffRequestContext requests,
            RemittanceWorkflow workflow, CourierRemittanceHistory history, Environment environment) {
        requireTest(environment);
        this.requests = requests;
        this.workflow = workflow;
        this.history = history;
    }

    static void requireTest(Environment environment) {
        if (!"TEST".equals(environment.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(environment.getProperty("identity.courier-native.environment"))
                || !"true".equals(environment.getProperty("identity.courier-native.enabled"))
                || !"SANDBOX".equals(environment.getProperty("customer.rollout")))
            throw new IllegalStateException("REMITTANCE_HISTORY_UNAVAILABLE");
    }

    record Count(UUID receiptId, String countedAt, long countedVnd, long acceptedVnd, long outstandingVnd,
                 long excessVnd, boolean discrepancy) {
        @Override public String toString() { return "Count[redacted]"; }
    }

    record Line(UUID collectionId, long declaredVnd,
                @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
                Count count) {
        @Override public String toString() { return "Line[redacted]"; }
    }

    record Receipt(UUID requestId, String submittedAt, List<Line> lines) {
        @Override public String toString() { return "Receipt[redacted]"; }
    }

    @PostMapping(value = "/api/v1/courier/sites/{stationId}/remittances/receipt", consumes = "application/json")
    public ResponseEntity<Receipt> lookup(@PathVariable String stationId, HttpServletRequest http) {
        var request = requests.current();
        if (http.getQueryString() != null) throw problem(400, "VALIDATION_FAILED");
        var station = uuid(stationId);
        var originalKey = key(http);
        var original = parse(http);
        // Identity owns the fresh transaction. Even a successful lookup can still fail at commit.
        var receipt = workflow.courier(request.encodedAccess(), request.requestId(), station,
                RemittanceAccess.Action.COURIER_HISTORY,
                (actor, access) -> history.lookup(access, actor, station, originalKey, original));
        // Never serialize a partial or unrelated result, even if an adapter breaks its contract.
        var expected = new HashMap<UUID, Item>();
        for (var item : original.items()) expected.put(item.collectionId(), item);
        var lines = new ArrayList<Line>();
        for (var line : receipt.lines()) {
            var item = expected.remove(line.collectionId());
            if (item == null || item.declaredVnd() != line.declaredVnd())
                throw problem(503, "SOURCE_UNAVAILABLE");
            lines.add(new Line(line.collectionId(), line.declaredVnd(), line.count().map(c ->
                    new Count(c.receiptId(), c.countedAt().toString(), mobileAmount(c.countedVnd()),
                            mobileAmount(c.acceptedVnd()), mobileAmount(c.outstandingVnd()),
                            mobileAmount(c.excessVnd()), c.discrepancy())).orElse(null)));
        }
        if (!expected.isEmpty()) throw problem(503, "SOURCE_UNAVAILABLE");
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(new Receipt(receipt.requestId(), receipt.submittedAt().toString(), lines));
    }

    // The native contract uses JSON numbers. A PostgreSQL bigint can exceed Number.MAX_SAFE_INTEGER.
    static long mobileAmount(long value) {
        if (value < 0 || value > 9_007_199_254_740_991L) throw problem(503, "SOURCE_UNAVAILABLE");
        return value;
    }

    static Original parse(HttpServletRequest http) {
        return parseOriginal(body(http, ORIGINAL));
    }

    static Original parseOriginal(tools.jackson.databind.JsonNode input) {
        if (!input.isObject() || !input.propertyNames().equals(ORIGINAL)) throw problem(400, "VALIDATION_FAILED");
        var items = input.get("items");
        if (!items.isArray()) throw problem(400, "VALIDATION_FAILED");
        var rows = new ArrayList<Item>();
        try {
            for (var item : items) {
                if (!item.isObject() || !item.propertyNames().equals(LINE)) throw problem(400, "VALIDATION_FAILED");
                var declared = item.get("declaredVnd");
                long amount = declared.isIntegralNumber() && declared.canConvertToLong() && declared.longValue() == 0
                        ? 0 : integer(declared);
                rows.add(new Item(uuid(text(item.get("collectionId"))), integer(item.get("assignmentVersion")),
                        integer(item.get("dueVnd")), amount));
            }
            return new Original(new Reference(uuid(text(input.get("shiftId"))), integer(input.get("shiftVersion"))),
                    new Reference(uuid(text(input.get("shiftAssignmentId"))),
                            integer(input.get("shiftAssignmentVersion"))), rows);
        } catch (IllegalArgumentException invalid) {
            throw problem(400, "VALIDATION_FAILED");
        }
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> denied(Exception failure) {
        // Absent, mismatched, foreign and unverifiable commands share one opaque failure.
        return CourierCodReceiptHttp.error(failure);
    }
}
