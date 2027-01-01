package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementHistory;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.settlement.history.enabled", havingValue="true")
public final class SettlementHistoryHttp {
    private final ReconciliationHttpGuard guard;
    private final SettlementPreviewHttp.ReadAdmission admission;
    private final CodSettlementHistory history;

    public SettlementHistoryHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                 SettlementPreviewHttp.ReadAdmission admission, CodSettlementHistory history, Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);
        this.history=Objects.requireNonNull(history);
    }

    record Shipment(UUID shipmentId, String amountVnd) {
        @Override public String toString() { return "Shipment[redacted]"; }
    }
    record Deduction(UUID chargeId, UUID evidenceId, String version, String amountVnd) {
        @Override public String toString() { return "Deduction[redacted]"; }
    }
    record Event(UUID reference, String stage, String recordedAt, UUID resultReceipt) {
        @Override public String toString() { return "Event[redacted]"; }
    }
    record History(UUID periodId, UUID settlementId, String businessDate, List<Shipment> shipments,
                   List<Deduction> deductions, String grossVnd, String deductionsVnd, String netVnd, List<Event> events,
                   String sourceDigest) {
        @Override public String toString() { return "History[redacted]"; }
    }

    @PostMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/settlements/history",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/settlements/history"},
            consumes="application/json", produces="application/json")
    public ResponseEntity<History> history(@PathVariable String organizationId,HttpServletRequest http) {
        var session=guard.authenticate(http);
        if (http.getHeader("Idempotency-Key")!=null || http.getHeader("Content-Encoding")!=null)
            throw NetworkInput.invalid();
        var org=NetworkInput.id(organizationId);
        var day=ReconciliationHttpGuard.date(NetworkInput.body(http,Set.of("businessDate")));
        var read=new CodSettlementAccess.Operation(org,CodSettlementAccess.Action.READ,null);
        var result=admission.read(session,read,access -> history.onDate(access,org,day));
        if (result.isEmpty()) return ReconciliationHttpGuard.response(204).build();
        var h=result.orElseThrow();
        if (!org.equals(h.organization()) || !day.equals(h.businessDate()))
            throw new IllegalStateException("SETTLEMENT_HISTORY_UNAVAILABLE");
        return ReconciliationHttpGuard.response(200).body(new History(h.period(),h.settlement(),day.toString(),
                h.shipments().stream().map(v -> new Shipment(v.shipment(),Long.toString(v.amountVnd()))).toList(),
                h.deductions().stream().map(v -> new Deduction(v.charge(),v.evidence(),
                        Long.toString(v.version()),Long.toString(v.amountVnd()))).toList(),
                Long.toString(h.grossVnd()),Long.toString(h.deductionsVnd()),Long.toString(h.netVnd()),
                h.events().stream().map(v -> new Event(v.reference(),v.stage().name(),
                        v.recordedAt().toString(),v.resultReceipt())).toList(),h.sourceDigest()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception error) {
        return ReconciliationHttpGuard.failure(error,"SETTLEMENT_HISTORY_UNAVAILABLE");
    }
}
