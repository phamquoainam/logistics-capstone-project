package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CounterObligations;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Station only. No payment, receipt of cash or custody transition. */
public final class JdbcCounterObligations implements CounterObligations {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcCounterObligations(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public UUID recordUnpaid(Access access, Binding issued, UUID requestId) {
        if (requestId == null || requestId.equals(new UUID(0,0))) throw unavailable();
        return resolve(access, issued, requestId);
    }

    @Override public UUID original(Access access, Binding issued) {
        return resolve(access, issued, null);
    }

    private UUID resolve(Access access, Binding b, UUID request) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw unavailable();
        var connection = holder.getConnection();
        try {
            access.requireCurrent(holder, b);
            if (TransactionSynchronizationManager.getResource(source) != holder
                    || holder.getConnection() != connection || holder.isRollbackOnly()) throw unavailable();
            if (request != null && jdbc.update("""
                    INSERT INTO finance.pilot_shipping_obligation(id,shipment_id,quote_id,amount_vnd,currency,state,payer,
                        method,policy_version,request_id,created_at,owner_type,counter_transaction_id,counter_transaction_version,
                        counter_site_id,counter_site_version,counter_operator_id,counter_input_fingerprint)
                    VALUES (?,?,?,?,'VND','UNPAID','SENDER','CASH_ON_HANDOVER','J3-STATION-UNPAID-V1',
                            ?,?,'WALK_IN',?,?,?,?,?,?)
                    """, UUID.randomUUID(),b.shipment(),b.quote(),b.totalVnd(),request,Timestamp.from(b.bookedAt()),
                    b.transaction(),b.version(),b.station(),b.stationVersion(),b.operator(),b.inputMac()) != 1)
                throw unavailable();
            var ids = jdbc.query("""
                    SELECT id FROM finance.pilot_shipping_obligation
                     WHERE owner_type='WALK_IN' AND policy_version='J3-STATION-UNPAID-V1'
                       AND currency='VND' AND state='UNPAID' AND payer='SENDER' AND method='CASH_ON_HANDOVER'
                       AND shipment_id=? AND quote_id=? AND amount_vnd=? AND created_at=?
                       AND counter_transaction_id=? AND counter_transaction_version=?
                       AND counter_site_id=? AND counter_site_version=? AND counter_operator_id=?
                       AND counter_input_fingerprint=?
                    """, (rs,n) -> rs.getObject(1,UUID.class), b.shipment(),b.quote(),b.totalVnd(),
                    Timestamp.from(b.bookedAt()),b.transaction(),b.version(),b.station(),b.stationVersion(),
                    b.operator(),b.inputMac());
            access.requireCurrent(holder,b);
            if (ids.size() != 1 || TransactionSynchronizationManager.getResource(source) != holder
                    || holder.getConnection() != connection || holder.isRollbackOnly()) throw unavailable();
            return ids.getFirst();
        } catch (RuntimeException failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COUNTER_OBLIGATION_UNAVAILABLE");
    }
}
