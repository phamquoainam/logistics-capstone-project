package com.elogistic.backend.pricing.internal.infrastructure;

import com.elogistic.backend.pricing.api.CounterQuoteReads;
import java.sql.Connection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST only. The admitted workflow owns the Station lock and the original physical transaction. */
public final class JdbcCounterQuoteReads implements CounterQuoteReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcCounterQuoteReads(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Consumed consumed(Access access, UUID quote) {
        if (access == null || quote == null || quote.equals(new UUID(0,0))) throw unavailable();
        var holder = resource(source);
        var connection = holder.getConnection();
        access.requireQuote(holder,quote);
        if (resource(source) != holder || holder.getConnection() != connection) throw unavailable();
        var rows = jdbc.query("""
            SELECT counter_transaction_id,counter_transaction_version,counter_site_id,id,consumed_by,
                   total_vnd,created_at,expires_at
              FROM pricing.pilot_quote
             WHERE id=? AND owner_type='WALK_IN' AND ordinary_goods_confirmed IS TRUE
               AND consumed_by IS NOT NULL AND consumed_at>=created_at AND consumed_at<expires_at
               AND xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
             FOR SHARE
            """, (rs,n) -> new Consumed(rs.getObject(1, UUID.class),rs.getLong(2),rs.getObject(3, UUID.class),
                Optional.empty(),rs.getObject(4, UUID.class),rs.getObject(5, UUID.class),
                rs.getLong(6),rs.getTimestamp(7).toInstant(),rs.getTimestamp(8).toInstant()),quote);
        if (rows.size() != 1) throw unavailable();
        access.requireQuote(holder,quote);
        if (resource(source) != holder || holder.getConnection() != connection) throw unavailable();
        return rows.getFirst();
    }

    static ConnectionHolder resource(DataSource source) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (java.sql.SQLException e) {
            throw unavailable();
        }
        return holder;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COUNTER_QUOTE_UNAVAILABLE");
    }
}
