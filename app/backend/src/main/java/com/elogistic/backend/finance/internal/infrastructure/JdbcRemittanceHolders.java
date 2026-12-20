package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.api.RemittanceHolders;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST only. Never derive the submitting audience or either participant from the request body. */
public final class JdbcRemittanceHolders implements RemittanceHolders {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcRemittanceShifts shifts;
    private final Action action;
    private final String side;

    public static RemittanceHolders courier(DataSource source) {
        return new JdbcRemittanceHolders(source, Action.SUBMIT);
    }

    public static RemittanceHolders cashier(DataSource source) {
        return new JdbcRemittanceHolders(source, Action.CLOSE);
    }

    private JdbcRemittanceHolders(DataSource source, Action action) {
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.action = action;
        this.side = action == Action.SUBMIT ? "COURIER" : "CASHIER";
        this.shifts = new JdbcRemittanceShifts(source, "TEST", new JdbcCashierShiftCommands(source, "TEST").openings());
    }

    @Override public Receipt declare(RemittanceAccess access, People people, UUID actor, UUID station,
                                     UUID key, Statement statement) {
        return execute(access, people, actor, station, key, statement, true);
    }

    @Override public Receipt receipt(RemittanceAccess access, People people, UUID actor, UUID station,
                                     UUID key, Statement statement) {
        return execute(access, people, actor, station, key, statement, false);
    }

    private record Pair(UUID courier, UUID cashier) {
        @Override public String toString() { return "Pair[redacted]"; }
    }

    private Pair participants(UUID actor, UUID station, Statement line) {
        var pairs = jdbc.query("""
                SELECT r.courier_id,s.cashier_id
                  FROM finance.cod_remittance_request r
                  JOIN finance.cod_remittance_item i ON i.request_id=r.id
                  JOIN finance.cod_cashier_shift_revision s ON (s.shift_id,s.revision)=(r.shift_id,r.shift_version)
                 WHERE r.environment='TEST' AND s.environment=r.environment AND s.shift_action='OPEN'
                   AND s.station_id=? AND s.shift_id=? AND s.revision=?
                   AND s.assignment_id=? AND s.assignment_version=? AND r.id=? AND i.collection_id=?
                   AND r.courier_id<>s.cashier_id
                   AND CASE WHEN ?='COURIER' THEN r.courier_id ELSE s.cashier_id END=?
                """, (rs,n) -> new Pair(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),
                station, line.shift().id(), line.shift().version(), line.assignment().id(),
                line.assignment().version(), line.requestId(), line.collectionId(), side, actor);
        if (pairs.size() != 1) throw unavailable();
        return pairs.getFirst();
    }

    private Receipt recorded(UUID actor, UUID key, Statement line) {
        var rows = jdbc.query("""
                SELECT id,holder,recorded_at,request_id,collection_id,side,
                       xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  FROM finance.cod_pending_holder_statement
                 WHERE environment='TEST' AND actor_id=? AND original_key=?
                """, (rs,n) -> {
            if (!rs.getBoolean(7)) throw unavailable();
            if (!line.requestId().equals(rs.getObject(4,UUID.class))
                    || !line.collectionId().equals(rs.getObject(5,UUID.class))
                    || !side.equals(rs.getString(6)) || !line.holder().name().equals(rs.getString(2)))
                throw new Conflict();
            return new Receipt(rs.getObject(1,UUID.class),line.holder(),rs.getTimestamp(3).toInstant());
        }, actor, key);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void requirePending(Statement line) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS (SELECT FROM finance.cod_count_receipt WHERE request_id=?)
                   AND NOT EXISTS (SELECT FROM finance.cod_shift_close_item WHERE request_id=?)
                """, Boolean.class, line.requestId(), line.requestId()))) throw unavailable();
    }

    private Receipt execute(RemittanceAccess access, People people, UUID actor, UUID station,
                            UUID key, Statement line, boolean write) {
        var tx = new CodTransaction(source, write);
        var resource = tx.requireCurrent();
        try {
            action.requireScope(resource, access, actor, station);
            if (people == null || key == null || key.equals(new UUID(0,0)) || line == null) throw unavailable();
            tx.requireCurrent();
            JdbcCashierShiftCommands.lockOriginalKey(jdbc, actor, key);
            JdbcRemittanceRequests.committed(tx.requireCurrent(), line.requestId(), true);
            var pair = participants(actor, station, line);
            var prior = recorded(actor, key, line);
            if (prior != null || !write) {
                // Original immutable assignment, even if the shift has since ended.
                people.requireDistinct(tx.requireCurrent(), station, pair.courier(), pair.cashier());
                action.requireScope(tx.requireCurrent(), access, actor, station);
                tx.requireCurrent();
                if (prior == null) throw unavailable();
                return prior;
            }
            var shift = shifts.forHolder(access, action, actor, station, line.shift(), line.assignment());
            if (!shift.cashierId().equals(pair.cashier()) || !pair.equals(participants(actor, station, line)))
                throw unavailable();
            people.requireDistinct(tx.requireCurrent(), station, pair.courier(), pair.cashier());
            tx.requireCurrent();
            requirePending(line);
            var rows = jdbc.query("""
                    INSERT INTO finance.cod_pending_holder_statement
                        (id,environment,request_id,collection_id,side,actor_id,holder,original_key,audit_id)
                    VALUES (gen_random_uuid(),'TEST',?,?,?,?,?,?,gen_random_uuid())
                    ON CONFLICT (request_id,collection_id,side) DO NOTHING
                    RETURNING id,holder,recorded_at
                    """, (rs,n) -> new Receipt(rs.getObject(1,UUID.class),Holder.valueOf(rs.getString(2)),
                            rs.getTimestamp(3).toInstant()), line.requestId(),line.collectionId(),side,actor,
                    line.holder().name(),key);
            if (rows.size() != 1) throw new Conflict();
            action.requireScope(tx.requireCurrent(), access, actor, station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    requirePending(line);
                }
            });
            return rows.getFirst();
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HOLDER_UNAVAILABLE");
    }
}
