package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V97 TEST only. Identity retains its private commit guard after the public callback expires. */
public final class JdbcReconciliationReceipts implements CodReconciliationReceipts {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcReconciliationReceipts(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw new Unavailable();
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
    }

    @Override public Receipt lookup(CodReconciliationAccess access, Original command) {
        Objects.requireNonNull(command);
        var holder = current();
        var connection = holder.getConnection();
        var assignment = access.requireCurrent(holder, command.organization());
        if (assignment == null || assignment.action() != CodReconciliationAccess.Action.READ
                || !command.organization().equals(assignment.organizationId())) throw new SecurityException();
        requireSame(holder, connection);
        var result = jdbc.query("""
                SELECT p.id, p.business_date, p.closed_at, p.line_count, p.matched_vnd, p.snapshot_digest
                  FROM finance.cod_reconciliation_period p
                 WHERE p.organization_id=? AND p.actor_id=? AND p.original_key=? AND p.revision=1
                   AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                   AND p.closed_at >= p.ends_at
                   AND (SELECT count(*)=p.line_count AND
                               coalesce(sum(l.accepted_vnd) FILTER (WHERE l.outcome='MATCHED'),0)=p.matched_vnd
                          FROM finance.cod_reconciliation_line l WHERE l.period_id=p.id)
                """, (rs, n) -> {
            var date = rs.getObject(2, LocalDate.class);
            if (!command.day().equals(date) || !MessageDigest.isEqual(
                    HexFormat.of().parseHex(command.digest()), rs.getBytes(6))) return null;
            return new Receipt(rs.getObject(1, UUID.class), date, rs.getTimestamp(3).toInstant(),
                    rs.getInt(4), rs.getLong(5));
        }, command.organization(), assignment.actorId(), command.key());
        requireSame(holder, connection);
        if (!assignment.equals(access.requireCurrent(holder, command.organization()))) throw new SecurityException();
        requireSame(holder, connection);
        if (result.size() != 1) throw new Unavailable();
        if (result.getFirst() == null) throw new Conflict();
        return result.getFirst();
    }

    private void requireSame(ConnectionHolder expected, Connection connection) {
        if (current() != expected || expected.getConnection() != connection) throw new Unavailable();
    }

    private ConnectionHolder current() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || holder.isRollbackOnly()) throw new Unavailable();
        try {
            var connection = holder.getConnection();
            if (connection.getAutoCommit() || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED)
                throw new Unavailable();
            return holder;
        } catch (SQLException e) {
            throw new Unavailable();
        }
    }
}
