package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierRemittanceReads;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V96, issuer-owned READ_COMMITTED transaction. The optional TEST journal binds only the opening reader. */
public final class JdbcCashierRemittanceReads implements CashierRemittanceReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final JdbcRemittanceShifts shifts;

    public static CashierRemittanceReads testJournal(DataSource source) {
        return new JdbcCashierRemittanceReads(source, "TEST", new JdbcCashierShiftCommands(source, "TEST").openings());
    }

    public JdbcCashierRemittanceReads(DataSource source, String environment) {
        this(source, environment, JdbcRemittanceShifts.MISSING_OPENING);
    }

    JdbcCashierRemittanceReads(DataSource source, String environment, JdbcRemittanceShifts.OpeningSource openings) {
        this.source = Objects.requireNonNull(source);
        this.shifts = new JdbcRemittanceShifts(source, environment, openings);
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    @Override public Desk current(RemittanceAccess access, UUID cashier, UUID station) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, station);
            tx.requireCurrent();
            var current = candidate(cashier, station);
            return desk(shifts.forJournal(access, cashier, station, current.shift(), current.assignment()));
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    @Override public Desk assigned(RemittanceAccess access, UUID cashier, UUID station) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, station);
            tx.requireCurrent();
            var before = candidate(cashier, station);
            jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))",
                    (r,n) -> 0, "finance.remittance/v1/shift/" + before.shift().id());
            JdbcCashierShiftCommands.committed(tx, before.shift());
            var result = awaitingOpening(cashier, station, before);
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!result.equals(awaitingOpening(cashier, station, before))) throw unavailable();
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Desk awaitingOpening(UUID cashier, UUID station, Candidate expected) {
        var rows = jdbc.query("""
                SELECT s.starts_at,s.ends_at FROM finance.cod_cashier_shift_revision s
                WHERE s.environment=? AND s.station_id=? AND s.cashier_id=? AND s.shift_id=? AND s.revision=?
                  AND s.assignment_id=? AND s.assignment_version=? AND s.shift_action IN ('ASSIGN','REASSIGN')
                  AND NOT s.closed AND s.starts_at<=statement_timestamp() AND s.ends_at>statement_timestamp()
                  AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision n
                                  WHERE n.shift_id=s.shift_id AND n.revision>s.revision)
                """, (r,n) -> new Desk(station, expected.shift(), expected.assignment(),
                        r.getTimestamp(1).toInstant(), r.getTimestamp(2).toInstant()),
                environment, station, cashier, expected.shift().id(), expected.shift().version(),
                expected.assignment().id(), expected.assignment().version());
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    private Candidate candidate(UUID cashier, UUID station) {
        return candidate(jdbc, environment, cashier, station);
    }

    static Candidate candidate(JdbcTemplate jdbc, String environment, UUID cashier, UUID station) {
        var candidates = jdbc.query("""
                SELECT s.shift_id, s.revision, s.assignment_id, s.assignment_version
                  FROM finance.cod_cashier_shift_revision s
                 WHERE s.environment=? AND s.station_id=? AND s.cashier_id=? AND NOT s.closed
                   AND s.starts_at<=statement_timestamp() AND s.ends_at>statement_timestamp()
                   AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision n
                                    WHERE n.shift_id=s.shift_id AND n.revision>s.revision)
                 LIMIT 2
                """, (r, n) -> new Candidate(new Reference(r.getObject(1, UUID.class), r.getLong(2)),
                        new Reference(r.getObject(3, UUID.class), r.getLong(4))), environment, station, cashier);
        if (candidates.size() != 1) throw unavailable();
        return candidates.getFirst();
    }

    record Candidate(Reference shift, Reference assignment) {}

    private static Desk desk(CashierShift shift) {
        return new Desk(shift.stationId(), shift.shift(), shift.assignment(), shift.start(), shift.end());
    }

    @Override public Page list(RemittanceAccess access, UUID cashier, Desk desk, Optional<UUID> courier,
                               Filter filter, Optional<UUID> after, int limit) {
        return read(access, cashier, desk, courier, filter, after, limit, false);
    }

    @Override public Page history(RemittanceAccess access, UUID cashier, Desk closed, Optional<UUID> courier,
                                  Filter filter, Optional<UUID> after, int limit) {
        return read(access, cashier, closed, courier, filter, after, limit, true);
    }

    @Override public Desk recoverClosing(RemittanceAccess access, UUID cashier, Desk before, UUID originalKey) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            if (before == null || before.shift() == null
                    || before.shift().version() == Long.MAX_VALUE || originalKey == null
                    || originalKey.equals(new UUID(0, 0))) throw unavailable();
            // Only a search binding. Require the recorded command, both immutable revisions
            // and the original amounts independently of any prior browser state.
            var closed = new Desk(before.stationId(), new Reference(before.shift().id(), before.shift().version() + 1),
                    before.assignment(), before.start(), before.end());
            var version = historicalVersion(access, cashier, closed, tx, Optional.of(originalKey));
            var snapshot = totals(closed, version);
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, closed.stationId());
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!snapshot.equals(totals(closed, version))) throw unavailable();
                }
            });
            return closed;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // V96 and V96.1 preserve both revisions. The journal belongs to the predecessor,
    // while the caller must present the exact, immutable closing receipt revision.
    private long historicalVersion(RemittanceAccess access, UUID cashier, Desk closed, CodTransaction tx,
                                   Optional<UUID> closingKey) {
        Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, closed.stationId());
        tx.requireCurrent();
        if (closed.shift() == null || closed.assignment() == null) throw unavailable();
        JdbcRemittanceClosures.requireCommitted(tx.requireCurrent(), closed.shift());
        var revisions = jdbc.query("""
                SELECT s.revision,c.starts_at,c.ends_at
                  FROM finance.cod_cashier_shift_revision c
                  JOIN finance.cod_cashier_shift_revision s
                    ON s.shift_id=c.shift_id AND s.revision=c.revision-1 AND NOT s.closed
                   AND (s.environment,s.station_id,s.cashier_id,s.assignment_id,s.assignment_version,s.starts_at,s.ends_at)
                     = (c.environment,c.station_id,c.cashier_id,c.assignment_id,c.assignment_version,c.starts_at,c.ends_at)
                 WHERE c.environment=? AND c.station_id=? AND c.cashier_id=? AND c.actor_id=c.cashier_id
                   AND c.shift_id=? AND c.revision=? AND c.closed AND c.assignment_id=? AND c.assignment_version=?
                   AND (?::uuid IS NULL OR c.original_key=?)
                """, (rs, n) -> {
            if (!rs.getTimestamp(2).toInstant().equals(closed.start())
                    || !rs.getTimestamp(3).toInstant().equals(closed.end())) throw unavailable();
            return rs.getLong(1);
        }, environment, closed.stationId(), cashier, closed.shift().id(), closed.shift().version(),
                closed.assignment().id(), closed.assignment().version(), closingKey.orElse(null), closingKey.orElse(null));
        if (revisions.size() != 1) throw unavailable();
        return revisions.getFirst();
    }

    private Page read(RemittanceAccess access, UUID cashier, Desk desk, Optional<UUID> courier,
                      Filter filter, Optional<UUID> after, int limit, boolean history) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            if (desk == null || courier == null || after == null || filter == null || limit < 1 || limit > 100
                    || courier.filter(new UUID(0, 0)::equals).isPresent()) throw unavailable();
            long version;
            if (history) {
                version = historicalVersion(access, cashier, desk, tx, Optional.empty());
            } else {
                var actual = shifts.forJournal(access, cashier, desk.stationId(), desk.shift(), desk.assignment());
                if (!desk(actual).equals(desk)) throw unavailable();
                version = actual.shift().version();
            }
            var result = rows(desk, version, courier.orElse(null), filter, after.orElse(null), limit);
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, desk.stationId());
            tx.requireCurrent();
            // Open shifts are locked, closed revisions are immutable. Also reject our own later writes.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!result.equals(rows(desk, version, courier.orElse(null), filter, after.orElse(null), limit)))
                        throw unavailable();
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // Read the entire locked shift, independently of the request cursor. The predecessor of
    // an immutable closure must still reconcile to the receipt. Never count pending cash as lost.
    private Totals totals(Desk desk, long version) {
        return jdbc.queryForObject("""
                WITH requests AS (
                    SELECT id,item_count FROM finance.cod_remittance_request
                    WHERE environment=? AND shift_id=? AND shift_version=?
                ), amounts AS (
                    SELECT count(i.collection_id) items,
                           count(*) FILTER (WHERE c.id IS NULL) pending,
                           count(k.discrepancy_id) discrepancies,
                           coalesce(sum(i.due_vnd),0) due, coalesce(sum(i.declared_vnd),0) declared,
                           coalesce(sum(i.due_vnd) FILTER (WHERE c.id IS NULL),0) waiting,
                           coalesce(sum(k.counted_vnd),0) counted, coalesce(sum(k.accepted_vnd),0) accepted,
                           coalesce(sum(k.outstanding_vnd),0) shortage, coalesce(sum(k.excess_vnd),0) excess,
                           count(c.id) receipts, count(k.collection_id) counts
                      FROM requests r JOIN finance.cod_remittance_item i ON i.request_id=r.id
                      LEFT JOIN finance.cod_count_receipt c ON c.request_id=r.id
                      LEFT JOIN finance.cod_count_item k ON (k.request_id,k.collection_id)=(i.request_id,i.collection_id)
                )
                SELECT a.* FROM amounts a JOIN finance.cod_cashier_shift_revision s
                  ON s.environment=? AND s.shift_id=? AND s.revision=?
                 WHERE a.items=(SELECT coalesce(sum(item_count),0) FROM requests)
                   AND a.receipts=a.counts AND a.due=a.waiting+a.accepted+a.shortage
                   AND a.counted=a.accepted+a.excess
                   AND (NOT s.closed OR
                      (s.item_count,s.pending_count,s.discrepancy_count,s.due_vnd,s.declared_vnd,s.counted_vnd,s.accepted_vnd)
                      = (a.items,a.pending,a.discrepancies,a.due,a.declared,a.counted,a.accepted))
                """, (rs, n) -> new Totals(rs.getInt("items"), rs.getInt("pending"), rs.getInt("discrepancies"),
                rs.getBigDecimal("due").longValueExact(), rs.getBigDecimal("declared").longValueExact(),
                rs.getBigDecimal("waiting").longValueExact(), rs.getBigDecimal("counted").longValueExact(),
                rs.getBigDecimal("accepted").longValueExact(), rs.getBigDecimal("shortage").longValueExact(),
                rs.getBigDecimal("excess").longValueExact()),
                environment, desk.shift().id(), version, environment, desk.shift().id(), desk.shift().version());
    }

    private Page rows(Desk desk, long version, UUID courier, Filter filter, UUID after, int limit) {
        // Include the cursor itself to prove it still belongs to this desk and result set.
        var rows = jdbc.query("""
                WITH selected AS (
                  SELECT r.id, r.recorded_at, r.courier_id, r.item_count, c.id receipt, c.recorded_at counted_at
                    FROM finance.cod_remittance_request r
                    LEFT JOIN finance.cod_count_receipt c ON c.request_id=r.id
                   WHERE r.environment=? AND r.shift_id=? AND r.shift_version=?
                     AND (?::uuid IS NULL OR r.courier_id=?)
                     AND (?::uuid IS NULL OR (r.recorded_at,r.id) <=
                         (SELECT p.recorded_at,p.id FROM finance.cod_remittance_request p
                           WHERE p.id=? AND p.environment=r.environment AND p.shift_id=r.shift_id
                             AND p.shift_version=r.shift_version))
                     AND CASE ?::text
                       WHEN 'ALL' THEN true
                       WHEN 'PENDING' THEN c.id IS NULL
                       ELSE c.id IS NOT NULL AND (?::text='DISCREPANCY') = EXISTS (
                           SELECT FROM finance.cod_count_item k WHERE k.request_id=r.id AND k.discrepancy_id IS NOT NULL)
                     END
                   ORDER BY r.recorded_at DESC, r.id DESC LIMIT ?
                )
                SELECT s.id,s.recorded_at,s.courier_id,s.item_count,s.receipt,s.counted_at,
                       count(i.collection_id) items, sum(i.due_vnd) due, sum(i.declared_vnd) declared,
                       count(k.collection_id) counts, sum(k.counted_vnd) counted, sum(k.accepted_vnd) accepted,
                       sum(k.outstanding_vnd) outstanding,sum(k.excess_vnd) excess,count(k.discrepancy_id) discrepancies
                  FROM selected s LEFT JOIN finance.cod_remittance_item i ON i.request_id=s.id
                  LEFT JOIN finance.cod_count_item k ON (k.request_id,k.collection_id)=(i.request_id,i.collection_id)
                 GROUP BY s.id,s.recorded_at,s.courier_id,s.item_count,s.receipt,s.counted_at
                 ORDER BY s.recorded_at DESC,s.id DESC
                """, (rs, n) -> request(rs), environment, desk.shift().id(), version,
                courier, courier, after, after, filter.name(), filter.name(), limit + (after == null ? 1 : 2));
        if (after != null) {
            if (rows.isEmpty() || !rows.getFirst().requestId().equals(after)) throw unavailable();
            rows.removeFirst();
        }
        var totals = totals(desk, version);
        if (rows.size() <= limit) return new Page(desk, totals, rows, Optional.empty());
        return new Page(desk, totals, rows.subList(0, limit), Optional.of(rows.get(limit - 1).requestId()));
    }

    private static Request request(ResultSet rs) throws SQLException {
        int size = rs.getInt("item_count");
        var receipt = rs.getObject("receipt", UUID.class);
        if (size < 1 || rs.getInt("items") != size || rs.getInt("counts") != (receipt == null ? 0 : size))
            throw unavailable();
        long due = rs.getBigDecimal("due").longValueExact();
        Optional<Count> count = Optional.empty();
        if (receipt != null) {
            var observed = new Count(receipt, rs.getTimestamp("counted_at").toInstant(),
                    rs.getBigDecimal("counted").longValueExact(), rs.getBigDecimal("accepted").longValueExact(),
                    rs.getBigDecimal("outstanding").longValueExact(), rs.getBigDecimal("excess").longValueExact(),
                    rs.getInt("discrepancies"));
            if (Math.addExact(observed.acceptedVnd(), observed.outstandingVnd()) != due
                    || Math.addExact(observed.acceptedVnd(), observed.excessVnd()) != observed.countedVnd())
                throw unavailable();
            count = Optional.of(observed);
        }
        return new Request(rs.getObject("id", UUID.class), rs.getTimestamp("recorded_at").toInstant(),
                rs.getObject("courier_id", UUID.class), size, due, rs.getBigDecimal("declared").longValueExact(), count);
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("COD_CASHIER_JOURNAL_UNAVAILABLE"); }
}
