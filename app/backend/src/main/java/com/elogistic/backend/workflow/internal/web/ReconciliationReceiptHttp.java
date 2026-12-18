package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Receipt;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import com.elogistic.backend.finance.api.CodReconciliationHistory;
import java.time.LocalDate;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.date;
import static com.elogistic.backend.workflow.internal.web.ReconciliationHttpGuard.response;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** R24 TEST read-only access. The Finance guard and live Identity admission remain mandatory. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.reconciliation.read.enabled", havingValue = "true")
public final class ReconciliationReceiptHttp {
    /** Bind the current CSRF-verified FINANCE session to READ on one organization, through commit. */
    public interface ReadAdmission {
        <T> T read(StaffRequestContext.Request session, UUID organization,
                     Function<CodReconciliationAccess, T> work);
    }

    private final ReconciliationHttpGuard guard;
    private final ReadAdmission admission;
    private final CodReconciliationReceipts receipts;
    private final CodReconciliationHistory history;

    public ReconciliationReceiptHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            ReadAdmission admission, CodReconciliationReceipts receipts, CodReconciliationHistory history, Environment env) {
        guard = new ReconciliationHttpGuard(requests,env);
        this.admission = Objects.requireNonNull(admission);
        this.history = Objects.requireNonNull(history);
        this.receipts = Objects.requireNonNull(receipts);
    }

    record View(UUID periodId, String businessDate, String closedAt, int lineCount, String matchedVnd) {
        @Override public String toString() { return "ReconciliationView[redacted]"; }
    }

    @PostMapping(value = "/api/v1/finance-operations/organizations/{organizationId}/reconciliation/receipt",
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<View> lookup(@PathVariable String organizationId, HttpServletRequest http) {
        var session = guard.authenticate(http);
        var command = parse(organizationId, http);
        var receipt = admission.read(session, command.organization(), access -> receipts.lookup(access, command));
        if (receipt == null || !command.day().equals(receipt.day())) throw new CodReconciliationReceipts.Unavailable();
        return response(200).body(new View(receipt.period(), receipt.day().toString(), receipt.closedAt().toString(),
                receipt.lines(), Long.toString(receipt.matchedVnd())));
    }

    record Row(UUID shipmentId, String expectedVnd, UUID collectionId, String collectedVnd,
               UUID countReceiptId, String acceptedVnd, String outcome) {
        static Row of(CodReconciliationHistory.Line source) {
            return new Row(source.shipment(), Long.toString(source.expectedVnd()), source.collection(),
                    Objects.toString(source.collectedVnd(),null), source.countReceipt(),
                    Objects.toString(source.acceptedVnd(),null), source.outcome().name());
        }
        @Override public String toString() { return "ReconciliationRow[redacted]"; }
    }

    record History(View period, java.util.List<Row> lines, UUID nextShipment) {
        @Override public String toString() { return "ReconciliationHistory[redacted]"; }
    }

    @PostMapping(value = "/api/v1/finance-operations/organizations/{organizationId}/reconciliation/history",
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<History> history(@PathVariable String organizationId, HttpServletRequest http) {
        return page(organizationId,http,CodReconciliationHistory.Filter.ALL);
    }

    @PostMapping(value = "/api/v1/finance-operations/organizations/{organizationId}/reconciliation/exceptions",
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<History> exceptions(@PathVariable String organizationId, HttpServletRequest http) {
        return page(organizationId,http,CodReconciliationHistory.Filter.EXCLUDED);
    }

    private ResponseEntity<History> page(String organizationId, HttpServletRequest http,
                                          CodReconciliationHistory.Filter filter) {
        var session = guard.authenticate(http);
        if (http.getHeader("Idempotency-Key") != null) throw NetworkInput.invalid();
        var input = NetworkInput.body(http,Set.of("businessDate","afterShipment","limit"));
        var count = input.get("limit");
        if (count == null || !count.isIntegralNumber() || !count.canConvertToInt()
                || count.intValue() < 1 || count.intValue() > 50) throw NetworkInput.invalid();
        var after = input.has("afterShipment") ? NetworkInput.id(NetworkInput.string(input,"afterShipment",36)) : null;
        var query = new CodReconciliationHistory.Query(NetworkInput.id(organizationId),date(input),
                filter,after,count.intValue());
        var result = admission.read(session,query.organization(),access -> history.history(access,query));
        result.verify(query);
        var period = result.period();
        var rows = result.lines().stream().map(Row::of).toList();
        return response(200).body(new History(new View(period.period(),period.day().toString(),
                period.closedAt().toString(),period.lines(),Long.toString(period.matchedVnd())),rows,
                result.hasMore() ? rows.getLast().shipmentId() : null));
    }

    private static Original parse(String organization, HttpServletRequest request) {
        var fields = Set.of("businessDate", "snapshotDigest");
        var body = NetworkInput.body(request, fields);
        if (!body.propertyNames().equals(fields) || !body.get("businessDate").isString()
                || !body.get("snapshotDigest").isString()) throw NetworkInput.invalid();
        try {
            return new Original(NetworkInput.id(organization), date(body),
                    NetworkInput.key(request), body.get("snapshotDigest").stringValue());
        } catch (IllegalArgumentException invalid) {
            throw NetworkInput.invalid();
        }
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception failure) {
        if (failure instanceof NetworkInput.Problem problem && problem.status == 400)
            return response(400).body(Map.of("code","VALIDATION_FAILED"));
        if (failure instanceof SecurityException)
            return response(403).body(Map.of("code","ACCESS_DENIED"));
        if (failure instanceof CodReconciliationReceipts.Conflict)
            return response(409).body(Map.of("code","RECONCILIATION_ORIGINAL_CONFLICT"));
        return response(503).body(Map.of("code","RECONCILIATION_RECEIPT_UNAVAILABLE"));
    }
}
