package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** BL-501 TEST only, within the original payer HTTPS request, after the intent has committed.
 * Each step must re-enter the authenticated payer admission in its own transaction. */
public final class BatchSettlementCredit {
    private BatchSettlementCredit() {}

    public static void finish(JdbcTemplate jdbc, ApplicationContext host, CodSettlementAccess.Operation operation,
                              Consumer<Consumer<CodSettlementAccess>> admit) {
        if (!SettlementTestConfiguration.enabled(host.getEnvironment())
                || operation.action() != CodSettlementAccess.Action.PAYOUT
                || TransactionSynchronizationManager.isActualTransactionActive()) throw new SecurityException();
        var posting = host.getBean(JdbcSimulatedPayoutReceipts.class);
        var gateway = host.getBean(JdbcSettlementPayout.class);
        record Intent(Original command, UUID attempt, long net) {}
        var intent = jdbc.queryForObject("""
                SELECT e.settlement_id,e.id,e.previous_id,encode(s.source_digest,'hex') AS digest,
                       s.gross_vnd-s.deductions_vnd AS net
                  FROM finance.cod_settlement_event e JOIN finance.cod_settlement s USING(settlement_id)
                 WHERE s.organization_id=? AND s.environment='TEST' AND s.policy_version='DEC-19' AND s.currency='VND'
                   AND s.item_count=2 AND s.deduction_count=2 AND s.gross_vnd=691356 AND s.gross_vnd>s.deductions_vnd
                   AND e.original_key=? AND e.revision=3 AND e.kind='PAYOUT_REQUESTED'
                   AND e.content_digest=s.source_digest AND e.result_receipt_id IS NULL
                   AND NOT EXISTS (SELECT FROM finance.cod_settlement_event x WHERE x.settlement_id=s.settlement_id AND x.revision>3)
                   AND NOT EXISTS (SELECT FROM finance.cod_simulated_payout_receipt x WHERE x.settlement_id=s.settlement_id)
                """, (rs, n) -> new Intent(new Original(operation, rs.getObject("previous_id", UUID.class), null,
                        rs.getObject("settlement_id", UUID.class), 2, rs.getString("digest")),
                        rs.getObject("id", UUID.class), rs.getLong("net")), operation.organization(), operation.key());
        var original = intent.command();
        admit.accept(access -> {
            var proof = posting.post(access, original, intent.attempt());
            if (!proof.succeeded() || !intent.attempt().equals(proof.attempt())
                    || !operation.key().equals(proof.originalKey()) || proof.amountVnd() != intent.net()
                    || !original.settlement().equals(proof.settlement())) throw new IllegalStateException("CREDIT_MISMATCH");
        });
        var request = new JdbcSettlementPayout.Request(operation.organization(), original.settlement(),
                original.reference(), original.revision(), original.digest(), operation.key());
        admit.accept(access -> {
            var recovered = gateway.recover(access, request);
            if (recovered.status() != JdbcSettlementPayout.Status.PAID || recovered.resultReceipt() == null
                    || !intent.attempt().equals(recovered.attempt()) || recovered.amountVnd() != intent.net())
                throw new IllegalStateException("CREDIT_UNRESOLVED");
        });
    }
}
