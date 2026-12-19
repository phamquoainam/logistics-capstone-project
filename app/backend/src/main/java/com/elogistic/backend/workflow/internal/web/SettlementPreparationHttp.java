package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.CodSettlementPreparation;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** TEST only. Recheck the reviewed snapshot, reserve once and return the original preparation receipt. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.settlement.prepare.enabled",havingValue="true")
public final class SettlementPreparationHttp {
    /** The issuer binds this POST, key, organization and READ + PREPARE until commit. */
    public interface Admission {
        <T> T prepare(StaffRequestContext.Request request, Operation operation, Function<CodSettlementAccess,T> work);
    }

    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodSettlementPreparation preparations;

    public SettlementPreparationHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                     Admission admission, CodSettlementPreparation preparations, Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);
        this.preparations=Objects.requireNonNull(preparations);
    }

    @PostMapping(value="/api/v1/finance-operations/organizations/{organizationId}/settlements/prepare",
            consumes="application/json",produces="application/json")
    public ResponseEntity<SettlementReceiptHttp.View> prepare(@PathVariable String organizationId, HttpServletRequest http) {
        var session=guard.authenticate(http);
        if (http.getHeader("Content-Encoding")!=null || http.getHeader("If-Match")!=null) throw NetworkInput.invalid();
        var input=NetworkInput.body(http,Set.of("periodId","businessDate","sourceDigest"));
        Original original;
        try {
            var op=new Operation(NetworkInput.id(organizationId),Action.PREPARE,NetworkInput.key(http));
            original=new Original(op,NetworkInput.id(NetworkInput.string(input,"periodId",36)),
                    ReconciliationHttpGuard.date(input),null,0,NetworkInput.string(input,"sourceDigest",64));
        } catch (IllegalArgumentException bad) {
            throw NetworkInput.invalid();
        }
        var body=admission.prepare(session,original.command(),access -> {
            var row=preparations.prepareReviewed(access,original);
            if (!original.equals(row.original())) throw new IllegalStateException("SETTLEMENT_PREPARATION_UNAVAILABLE");
            return new SettlementReceiptHttp.View(row.settlement(),row.reference(),Long.toString(row.netVnd()),
                    row.stage().name(),row.resultReceipt());
        });
        return ReconciliationHttpGuard.response(200).body(Objects.requireNonNull(body));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception error) {
        if (error instanceof CodSettlementPreparation.Conflict)
            return ReconciliationHttpGuard.response(409).body(Map.of("code","SETTLEMENT_PREPARATION_CONFLICT"));
        return ReconciliationHttpGuard.failure(error,"SETTLEMENT_PREPARATION_UNAVAILABLE");
    }
}
