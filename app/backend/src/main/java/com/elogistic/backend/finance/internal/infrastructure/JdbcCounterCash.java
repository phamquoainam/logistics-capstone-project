package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CounterFeeReceipts;
import com.elogistic.backend.finance.api.CounterFreightPayments;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries;
import com.elogistic.backend.finance.internal.domain.SimulatedFreightEntries.Obligation;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit TEST composition only. The issuer owns the OPS session, duty and revision locks. */
public final class JdbcCounterCash implements CounterFreightPayments, CounterFeeReceipts {
    private final DataSource source;
    private final BooleanSupplier enabled;
    private final JdbcTemplate jdbc;

    public JdbcCounterCash(DataSource source, String environment, BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public CommittedCash record(CounterFreightPayments.Access access, Command command) {
        return inTransaction(scope -> {
            Binding binding = Objects.requireNonNull(access.requireCurrent(scope.holder, command));
            scope.check();
            // Lock order is counter revision, then immutable Finance obligation. Read after waiting.
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('J3/FREIGHT/' || ?::text,0))",
                    rs -> {}, command.obligation());
            if (!binding.equals(access.requireCurrent(scope.holder, command))) throw unavailable();
            scope.check();
            var rows = jdbc.query("""
                    SELECT id,shipment_id,quote_id,amount_vnd FROM finance.pilot_shipping_obligation
                     WHERE id=? AND owner_type='WALK_IN' AND policy_version='J3-STATION-UNPAID-V1'
                       AND state='UNPAID' AND method='CASH_ON_HANDOVER' AND currency='VND' AND payer='SENDER'
                       AND counter_transaction_id=? AND counter_transaction_version=?
                       AND counter_site_id=? AND counter_operator_id=?
                    """, (rs,n) -> new Obligation(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),
                    rs.getObject(3,UUID.class),rs.getLong(4)),command.obligation(),binding.transaction(),
                    binding.version(),binding.station(),binding.actor());
            if (rows.size()!=1) throw conflict();
            var due = rows.getFirst();
            if (due.amountVnd()!=command.receivedVnd()) throw conflict();
            var entries = SimulatedFreightEntries.payment(due,binding,command);
            var originals = jdbc.query("""
                    SELECT operation_key FROM finance.freight_transaction WHERE obligation_id=?
                    """, (rs,n) -> rs.getObject(1,UUID.class),due.id());
            if (!originals.isEmpty()) {
                if (!originals.getFirst().equals(command.originalKey())) throw conflict();
            } else {
                UUID receipt = UUID.randomUUID();
                try {
                    if (jdbc.update("""
                            INSERT INTO finance.freight_transaction(receipt_id,obligation_id,counter_id,
                                counter_version,site_id,actor_id,operation_key,amount_vnd,currency,policy,content_digest)
                            VALUES (?,?,?,?,?,?,?,?,'VND','DEC11_STATION_CASH_V1',
                                    sha256(uuid_send(?) || uuid_send(?) || int8send(?)))
                            """, receipt,due.id(),binding.transaction(),binding.version(),binding.station(),
                            binding.actor(),command.originalKey(),due.amountVnd(),due.id(),command.originalKey(),
                            due.amountVnd())!=1) throw unavailable();
                } catch (DuplicateKeyException duplicate) {
                    throw conflict();
                }
                for (var entry : entries) {
                    if (jdbc.update("""
                            INSERT INTO finance.freight_entry(receipt_id,site_id,amount_vnd,side,account)
                            VALUES (?,?,?,?,?)
                            """,receipt,entry.station(),entry.vnd(),entry.side().name(),entry.account().name())!=1)
                        throw unavailable();
                }
            }
            var result = receipt(binding.transaction(),binding.version(),command.originalKey(),false);
            if (!binding.equals(access.requireCurrent(scope.holder, command))) throw unavailable();
            return result;
        });
    }

    @Override public CommittedCash byOriginalKey(CounterFeeReceipts.Access access, UUID transaction,
                                                 long version, UUID originalKey) {
        return inTransaction(scope -> {
            access.requireReceipt(scope.holder,transaction,version,originalKey);
            scope.check();
            var result = receipt(transaction,version,originalKey,true);
            access.requireReceipt(scope.holder,transaction,version,originalKey);
            return result;
        });
    }

    private CommittedCash receipt(UUID transaction, long version, UUID key, boolean committedOnly) {
        var receipts = jdbc.query("""
                SELECT t.receipt_id,t.site_id,o.quote_id,o.shipment_id,t.amount_vnd,t.recorded_at
                  FROM finance.freight_transaction t
                  JOIN finance.pilot_shipping_obligation o ON o.id=t.obligation_id
                 WHERE t.counter_id=? AND t.counter_version=? AND t.operation_key=?
                   AND (NOT ? OR t.posting_xid IS DISTINCT FROM pg_current_xact_id_if_assigned())
                   AND (SELECT count(*) FROM finance.freight_entry e WHERE e.receipt_id=t.receipt_id)=2
                """, (rs,n) -> new CommittedCash(rs.getObject(1,UUID.class),key,transaction,version,
                rs.getObject(2,UUID.class), Optional.empty(),rs.getObject(3,UUID.class),rs.getObject(4,UUID.class),
                rs.getLong(5),rs.getObject(6, OffsetDateTime.class).toInstant()),transaction,version,key,committedOnly);
        if (receipts.size()!=1) throw new IllegalStateException("COUNTER_PAYMENT_UNRESOLVED");
        return receipts.getFirst();
    }

    private CommittedCash inTransaction(Function<Scope,CommittedCash> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            var scope = new Scope(holder);
            scope.check();
            var receipt = work.apply(scope);
            scope.check();
            TransactionSynchronizationManager.registerSynchronization(scope);
            return receipt;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // Retain only private checks. The public admission callbacks expire when the issuer returns.
    private final class Scope implements TransactionSynchronization {
        private final Thread thread = Thread.currentThread();
        private final ConnectionHolder holder;
        private final Connection connection;

        Scope(ConnectionHolder holder) {
            this.holder = holder;
            connection = holder.getConnection();
        }

        void check() {
            try {
                if (thread!=Thread.currentThread() || !enabled.getAsBoolean() || holder.isRollbackOnly()
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                        || TransactionSynchronizationManager.getResource(source)!=holder
                        || holder.getConnection()!=connection || connection.getAutoCommit()
                        || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                    throw unavailable();
            } catch (SQLException ex) {
                throw unavailable();
            }
        }

        @Override public void beforeCommit(boolean readOnly) { check(); }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COUNTER_PAYMENT_UNAVAILABLE");
    }

    private static IllegalStateException conflict() {
        return new IllegalStateException("COUNTER_PAYMENT_CONFLICT");
    }
}
