package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.api.CodSettlementPayout;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** TEST only. Separate the intent, optional simulated posting and receipt recovery transactions. */
@RestController
@Profile("customer")
@ConditionalOnProperty(name="finance.settlement.payout.enabled",havingValue="true")
public final class SettlementPayoutHttp {
    /** The issuer binds this POST, key, organization and READ + PAYOUT until commit. */
    public interface Admission {
        <T> T payout(StaffRequestContext.Request request, Operation operation, Function<CodSettlementAccess,T> work);
    }

    private final ReconciliationHttpGuard guard;
    private final Admission admission;
    private final CodSettlementPayout payouts;
    private CodSettlementPayout.Simulation simulation;

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    void simulation(CodSettlementPayout.Simulation simulation) {
        this.simulation=simulation;
    }

    public SettlementPayoutHttp(@Qualifier("financeRequests") StaffRequestContext requests,
                                     Admission admission, CodSettlementPayout payouts, Environment env) {
        guard=new ReconciliationHttpGuard(requests,env);
        this.admission=Objects.requireNonNull(admission);
        this.payouts=Objects.requireNonNull(payouts);
    }

    @PostMapping(value={"/api/v1/finance-operations/organizations/{organizationId}/settlements/payout",
            "/api/v1/finance-operations/beneficiaries/{organizationId}/settlements/payout"},
            consumes="application/json",produces="application/json")
    public ResponseEntity<SettlementReceiptHttp.View> payout(@PathVariable String organizationId, HttpServletRequest http) {
        var session=guard.authenticate(http);
        var original=SettlementReceiptHttp.writeCommand(organizationId,http,Action.PAYOUT);
        var intent=admission.payout(session,original.command(),access -> {
            var receipt=payouts.requestApproved(access,original);
            SettlementReceiptHttp.verified(original,receipt);
            return receipt;
        });
        if (simulation!=null && intent.stage()==com.elogistic.backend.finance.api.CodSettlementHistory.Stage.PAYOUT_REQUESTED) {
            admission.payout(session,original.command(),access -> {
                simulation.post(access,intent);
                return Boolean.TRUE;
            });
            var result=admission.payout(session,original.command(),access -> simulation.recover(access,original));
            return ReconciliationHttpGuard.response(200).body(SettlementReceiptHttp.verified(original,result));
        }
        return ReconciliationHttpGuard.response(200).body(SettlementReceiptHttp.verified(original,intent));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String,String>> failure(Exception error) {
        if (error instanceof CodSettlementPayout.Conflict)
            return ReconciliationHttpGuard.response(409).body(Map.of("code","SETTLEMENT_PAYOUT_CONFLICT"));
        return ReconciliationHttpGuard.failure(error,"SETTLEMENT_PAYOUT_UNAVAILABLE");
    }
}
