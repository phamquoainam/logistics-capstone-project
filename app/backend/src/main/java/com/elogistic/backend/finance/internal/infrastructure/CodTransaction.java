package com.elogistic.backend.finance.internal.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Pin the caller's physical transaction. Never open a fallback connection. */
final class CodTransaction {
    private final DataSource source;
    private final Thread thread = Thread.currentThread();
    private final ConnectionHolder holder;
    private final Connection connection;
    private final boolean write;

    CodTransaction(DataSource source, boolean write) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder joined))
            throw unavailable();
        this.source = source;
        this.holder = joined;
        this.connection = joined.getConnection();
        this.write = write;
        requireCurrent();
    }

    ConnectionHolder requireCurrent() {
        if (Thread.currentThread() != thread || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.getResource(source) != holder
                || holder.getConnection() != connection
                || (write && TransactionSynchronizationManager.isCurrentTransactionReadOnly())) throw unavailable();
        try {
            if (connection.getAutoCommit() || (write && connection.isReadOnly())
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw unavailable();
        } catch (SQLException failure) {
            throw unavailable();
        }
        return holder;
    }

    void lockObligation(org.springframework.jdbc.core.JdbcTemplate jdbc, java.util.UUID obligation, boolean shared) {
        requireCurrent();
        String sql = shared
                ? "SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))"
                : "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))";
        jdbc.query(sql, (rs, index) -> 0, "finance.cod_collection/v1/obligation/" + obligation);
        requireCurrent();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_TRANSACTION_UNAVAILABLE");
    }
}
