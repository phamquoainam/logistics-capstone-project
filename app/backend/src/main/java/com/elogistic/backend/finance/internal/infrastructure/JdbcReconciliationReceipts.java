package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationReceipts;
import com.elogistic.backend.finance.api.CodReconciliationHistory;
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
public final class JdbcReconciliationReceipts implements CodReconciliationReceipts, CodReconciliationHistory {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcReconciliationReceipts(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw new Unavailable();
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
    }

    @Override public Receipt lookup(CodReconciliationAccess access, Original command) {
        Objects.requireNonNull(command);
        var result = authorized(access, command.organization(), assignment -> jdbc.query("""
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
        }, command.organization(), assignment.actorId(), command.key()));
        if (result.size() != 1) throw new Unavailable();
        if (result.getFirst() == null) throw new Conflict();
        return result.getFirst();
    }

    @Override public Page history(CodReconciliationAccess access, Query query) {
        return authorized(access, query.organization(), assignment -> {
            var summaries = jdbc.query("""
                    SELECT p.id, p.business_date, p.closed_at, p.line_count, p.matched_vnd
                      FROM finance.cod_reconciliation_period p
                     WHERE p.organization_id=? AND p.business_date=? AND p.revision=1
                       AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                       AND p.closed_at >= p.ends_at
                       AND (SELECT count(*)=p.line_count AND count(DISTINCT l.shipment_id)=p.line_count
                                   AND coalesce(sum(l.accepted_vnd) FILTER (WHERE l.outcome='MATCHED'),0)=p.matched_vnd
                              FROM finance.cod_reconciliation_line l WHERE l.period_id=p.id)
                    """, (rs,n) -> new Receipt(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
                            rs.getTimestamp(3).toInstant(), rs.getInt(4), rs.getLong(5)),
                    assignment.organizationId(), query.day());
            if (summaries.size() != 1) throw new Unavailable();
            var period = summaries.getFirst();
            // V97 never appends lines to a committed period. Read one extra row for pagination.
            boolean excluded = query.filter() == Filter.EXCLUDED;
            var rows = jdbc.query("""
                    SELECT shipment_id, expected_vnd, collection_id, collected_vnd,
                           count_receipt_id, accepted_vnd, outcome, exclusion_reason
                      FROM finance.cod_reconciliation_line
                     WHERE period_id=? AND (NOT ? OR outcome='EXCLUDED')
                       AND (?::uuid IS NULL OR shipment_id>=?)
                     ORDER BY shipment_id LIMIT ?
                    """, (rs,n) -> {
                var reason = rs.getString(8);
                Outcome outcome;
                try {
                    outcome = reason == null ? Outcome.MATCHED : Outcome.valueOf(reason);
                } catch (IllegalArgumentException unknown) { throw new Unavailable(); }
                if ((outcome == Outcome.MATCHED) != "MATCHED".equals(rs.getString(7))) throw new Unavailable();
                return new Line(rs.getObject(1,UUID.class),rs.getLong(2),rs.getObject(3,UUID.class),
                        rs.getObject(4,Long.class),rs.getObject(5,UUID.class),rs.getObject(6,Long.class),outcome);
            }, period.period(), excluded, query.afterShipment(), query.afterShipment(), query.limit()+2);
            if (query.afterShipment() != null) {
                if (rows.isEmpty() || !query.afterShipment().equals(rows.getFirst().shipment())) throw new Unavailable();
                rows = rows.subList(1,rows.size());
            }
            var result = new Page(assignment.organizationId(),period,
                    rows.subList(0,Math.min(rows.size(),query.limit())),rows.size()>query.limit());
            result.verify(query);
            return result;
        });
    }

    private <T> T authorized(CodReconciliationAccess access, UUID organization,
                             java.util.function.Function<CodReconciliationAccess.Assignment,T> read) {
        var holder = current();
        var connection = holder.getConnection();
        var assignment = access.requireCurrent(holder, organization);
        if (assignment == null || assignment.action() != CodReconciliationAccess.Action.READ
                || !organization.equals(assignment.organizationId())) throw new SecurityException();
        requireSame(holder, connection);
        var result = read.apply(assignment);
        requireSame(holder, connection);
        if (!assignment.equals(access.requireCurrent(holder, organization))) throw new SecurityException();
        requireSame(holder, connection);
        return result;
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
