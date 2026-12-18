package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Original;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Receipt;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** R24 TEST recovery only. The Finance guard and live Identity admission remain mandatory. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name = "finance.reconciliation.receipt.enabled", havingValue = "true")
public final class ReconciliationReceiptHttp {
    /** Bind the current CSRF-verified FINANCE session to READ on one organization, through commit. */
    public interface ReadAdmission {
        Receipt read(StaffRequestContext.Request session, UUID organization,
                     Function<CodReconciliationAccess, Receipt> work);
    }

    private final StaffRequestContext requests;
    private final ReadAdmission admission;
    private final CodReconciliationReceipts receipts;
    private final String origin;

    public ReconciliationReceiptHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            ReadAdmission admission, CodReconciliationReceipts receipts, Environment env) {
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"TEST".equals(env.getProperty("identity.finance-charges.environment"))
                || !"true".equals(env.getProperty("identity.finance-charges.enabled"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout")))
            throw new IllegalStateException("RECONCILIATION_DISABLED");
        origin = env.getRequiredProperty("customer.security.origin");
        if (!origin.startsWith("https://")) throw new IllegalStateException("RECONCILIATION_DISABLED");
        this.requests = Objects.requireNonNull(requests);
        this.admission = Objects.requireNonNull(admission);
        this.receipts = Objects.requireNonNull(receipts);
    }

    record View(UUID periodId, String businessDate, String closedAt, int lineCount, String matchedVnd) {
        @Override public String toString() { return "ReconciliationView[redacted]"; }
    }

    @PostMapping(value = "/api/v1/finance-operations/organizations/{organizationId}/reconciliation/receipt",
            consumes = "application/json", produces = "application/json")
    public ResponseEntity<View> lookup(@PathVariable String organizationId, HttpServletRequest http) {
        if (!http.isSecure() || !origin.equals(required(http, "Origin"))) throw new SecurityException();
        required(http, "X-CSRF-Token");
        var session = requests.current();
        if (session == null || session.requestId() == null || session.encodedAccess() == null
                || session.encodedAccess().isBlank()
                || !required(http, "Authorization").equals("Bearer " + session.encodedAccess()))
            throw new SecurityException();
        var command = parse(organizationId, http);
        var receipt = admission.read(session, command.organization(), access -> receipts.lookup(access, command));
        if (receipt == null || !command.day().equals(receipt.day())) throw new CodReconciliationReceipts.Unavailable();
        return response(200).body(new View(receipt.period(), receipt.day().toString(), receipt.closedAt().toString(),
                receipt.lines(), Long.toString(receipt.matchedVnd())));
    }

    private static String required(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders(name));
        if (values.size() != 1 || values.getFirst().isBlank()) throw new SecurityException();
        return values.getFirst();
    }

    private static Original parse(String organization, HttpServletRequest request) {
        var fields = Set.of("businessDate", "snapshotDigest");
        var body = NetworkInput.body(request, fields);
        if (!body.propertyNames().equals(fields) || !body.get("businessDate").isString()
                || !body.get("snapshotDigest").isString()) throw NetworkInput.invalid();
        var date = body.get("businessDate").stringValue();
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || date.startsWith("0000-")) throw NetworkInput.invalid();
        try {
            return new Original(NetworkInput.id(organization), LocalDate.parse(date),
                    NetworkInput.key(request), body.get("snapshotDigest").stringValue());
        } catch (DateTimeParseException | IllegalArgumentException invalid) {
            throw NetworkInput.invalid();
        }
    }

    private static ResponseEntity.BodyBuilder response(int status) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer");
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
