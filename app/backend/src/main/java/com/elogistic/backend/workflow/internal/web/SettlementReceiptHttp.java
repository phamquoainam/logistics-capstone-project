package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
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

/** Recover a committed command receipt with READ, never resubmit or reconcile a payout. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.settlement.receipt.enabled",havingValue="true")
public final class SettlementReceiptHttp {
    private static final Set<String> PREPARE=Set.of("action","periodId","businessDate","sourceDigest");
    private static final Set<String> NEXT=Set.of("action","settlementId","previousId","revision","sourceDigest");
    private final ReconciliationHttpGuard guard;
    private final SettlementPreviewHttp.ReadAdmission admission;
    private final CodSettlementReceipts receipts;

    public SettlementReceiptHttp(@Qualifier("financeRequests") StaffRequestContext requests,
            SettlementPreviewHttp.ReadAdmission admission, CodSettlementReceipts receipts, Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);
        this.receipts=Objects.requireNonNull(receipts);
    }

    record View(UUID settlementId, UUID receiptId, String netVnd, String stage, UUID resultReceipt) {
        @Override public String toString() { return "SettlementReceiptView[redacted]"; }
    }

    @PostMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/settlements/receipt",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/settlements/receipt"},
            consumes="application/json",produces="application/json")
    public ResponseEntity<View> lookup(@PathVariable String organizationId, HttpServletRequest http) {
        var session=guard.authenticate(http);
        var org=NetworkInput.id(organizationId);
        var input=parse(org,http);
        var receipt=admission.read(session,new Operation(org,Action.READ,null),access -> receipts.lookup(access,input));
        if (receipt.isEmpty()) return ReconciliationHttpGuard.response(204).build();
        return ReconciliationHttpGuard.response(200).body(verified(input,receipt.orElseThrow()));
    }

    private static Original parse(UUID org,HttpServletRequest http) {
        if (http.getHeader("Content-Encoding")!=null) throw NetworkInput.invalid();
        var key=NetworkInput.key(http);
        var input=NetworkInput.body(http,Set.of("action","periodId","businessDate","sourceDigest",
                "settlementId","previousId","revision"));
        try {
            var action=Action.valueOf(NetworkInput.string(input,"action",7));
            var op=new Operation(org,action,key);
            var digest=NetworkInput.string(input,"sourceDigest",64);
            if (action==Action.PREPARE && input.propertyNames().equals(PREPARE))
                return new Original(op,NetworkInput.id(NetworkInput.string(input,"periodId",36)),
                        ReconciliationHttpGuard.date(input),null,0,digest);
            if ((action==Action.APPROVE || action==Action.PAYOUT) && input.propertyNames().equals(NEXT))
                return successor(op,input,digest);
        } catch (IllegalArgumentException invalid) {
            throw NetworkInput.invalid();
        }
        throw NetworkInput.invalid();
    }

    static Original writeCommand(String organizationId,HttpServletRequest http,Action action) {
        if (http.getHeader("Content-Encoding")!=null || http.getHeader("If-Match")!=null) throw NetworkInput.invalid();
        var input=NetworkInput.body(http,Set.of("settlementId","previousId","revision","sourceDigest"));
        try {
            var op=new Operation(NetworkInput.id(organizationId),action,NetworkInput.key(http));
            return successor(op,input,NetworkInput.string(input,"sourceDigest",64));
        } catch (IllegalArgumentException bad) {
            throw NetworkInput.invalid();
        }
    }

    static View verified(Original original,CodSettlementReceipts.Receipt row) {
        if (!original.equals(row.original())) throw new IllegalStateException("SETTLEMENT_RECEIPT_UNAVAILABLE");
        return new View(row.settlement(),row.reference(),Long.toString(row.netVnd()),row.stage().name(),row.resultReceipt());
    }

    private static Original successor(Operation op,tools.jackson.databind.JsonNode input,String digest) {
        return new Original(op,NetworkInput.id(NetworkInput.string(input,"previousId",36)),null,
                NetworkInput.id(NetworkInput.string(input,"settlementId",36)),
                ReconciliationHttpGuard.positive(input.get("revision")),digest);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception error) {
        if (error instanceof CodSettlementReceipts.Conflict)
            return ReconciliationHttpGuard.response(409).body(Map.of("code","SETTLEMENT_KEY_CONFLICT"));
        return ReconciliationHttpGuard.failure(error,"SETTLEMENT_RECEIPT_UNAVAILABLE");
    }
}
