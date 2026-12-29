package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CounterFeeReceipts.CommittedCash;
import com.elogistic.backend.finance.api.CounterFreightPayments.Binding;
import com.elogistic.backend.finance.api.CounterFreightPayments.Command;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Obligation;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.RefundApproval;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** DEC-09. No bean, HTTP binding or default issuer. Only original, full Station cash is supported. */
final class JdbcSimulatedFreightRefunds {
    /** Lock both current authorities, approval, cancellation before service and successful simulation
     * proof bound to this key. Reject disputes or other adjustments. Retain locks through commit.
     * Read all original facts from their owners. Revalidation must permit this exact replay only. */
    interface Issuer {
        Decision requireLocked(UUID approvalId, UUID operationKey);
    }

    record Decision(RefundApproval approval, UUID executor, String reason, Obligation due,
                    Binding binding, Command payment, CommittedCash receipt) {
        @Override public String toString() { return "RefundDecision[redacted]"; }
    }
    record Receipt(UUID id, UUID payment, long amountVnd, Instant recordedAt) {
        @Override public String toString() { return "RefundReceipt[redacted]"; }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Issuer issuer;

    JdbcSimulatedFreightRefunds(String environment, DataSource source, Issuer issuer) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.issuer = Objects.requireNonNull(issuer);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setTimeout(10);
    }

    Optional<Receipt> byOriginalKey(UUID approvalId, UUID key) {
        return apply(approvalId,key,false);
    }

    Receipt record(UUID approvalId, UUID key) {
        return apply(approvalId,key,true).orElseThrow(JdbcSimulatedFreightRefunds::unavailable);
    }

    private Optional<Receipt> apply(UUID id, UUID key, boolean write) {
        if (id == null || key == null || key.equals(new UUID(0,0))
                || TransactionSynchronizationManager.isActualTransactionActive()) throw unavailable();
        return transaction.execute(status -> {
            var d = issuer.requireLocked(id,key);
            if (d == null || d.approval() == null || !id.equals(d.approval().id())
                    || d.reason() == null || !d.reason().matches("[A-Z][A-Z0-9_]{0,63}")) throw unavailable();
            var a = d.approval();
            // This pilot permits one full reversal. The original FK and unique payment key
            // exclude any other amount and any second reversal, including a concurrent one.
            SimulatedFreightEntries.refund(d.due(),d.binding(),d.payment(),d.receipt(),a,d.executor(),0);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!d.equals(issuer.requireLocked(id,key))) throw unavailable();
                }
            });
            var original = lookup(d,key);
            if (!write || original.isPresent()) return original;
            jdbc.update("""
                    INSERT INTO finance.freight_refund
                    (receipt_id,operation_key,payment_id,obligation_id,site_id,amount_vnd,approval_id,
                     approver_id,executor_id,cancellation_id,execution_proof,reason_code)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                    """,UUID.randomUUID(),key,a.paymentReceipt(),a.obligation(),d.receipt().station(),
                    a.amountVnd(),id,a.approver(),d.executor(),a.cancellation(),a.executionProof(),d.reason());
            // READ COMMITTED sees the winner after waiting. Disclose only a matching operation.
            var receipt = lookup(d,key);
            if (receipt.isEmpty()) throw unavailable();
            return receipt;
        });
    }

    private Optional<Receipt> lookup(Decision d, UUID key) {
        var a = d.approval();
        var rows = jdbc.query("""
                SELECT receipt_id,recorded_at FROM finance.freight_refund
                 WHERE operation_key=? AND payment_id=? AND obligation_id=? AND site_id=? AND amount_vnd=?
                   AND approval_id=? AND approver_id=? AND executor_id=? AND cancellation_id=?
                   AND execution_proof=? AND reason_code=?
                """, (rs,n) -> new Receipt(rs.getObject(1,UUID.class),a.paymentReceipt(),a.amountVnd(),
                rs.getObject(2,OffsetDateTime.class).toInstant()),key,a.paymentReceipt(),a.obligation(),
                d.receipt().station(),a.amountVnd(),a.id(),a.approver(),d.executor(),a.cancellation(),a.executionProof(),d.reason());
        return rows.stream().findFirst();
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("FREIGHT_REFUND_UNAVAILABLE"); }
}
