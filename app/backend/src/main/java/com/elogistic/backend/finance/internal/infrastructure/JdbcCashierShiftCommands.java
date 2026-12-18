package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CashierShiftAccess.Action;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.CashierShiftDirectory.Page;
import com.elogistic.backend.finance.api.CashierShiftDirectory.Row;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.internal.domain.CashierShift.State;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal V96.1 owner. No session minting, default bean or HTTP binding. */
final class JdbcCashierShiftCommands {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    JdbcCashierShiftCommands(DataSource source, String environment) {
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw unavailable();
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    record Receipt(CashierShift shift, UUID audit, Instant recordedAt) {
        @Override public String toString() { return "ShiftReceipt[redacted]"; }
    }

    // PostgreSQL exposes our own INSERT before commit. A receipt lookup or replay
    // must never treat that tentative revision as durable evidence.
    private record Pending(Object resource, Reference revision) implements TransactionSynchronization {
        @Override public String toString() { return "PendingShift[redacted]"; }
    }

    static void committed(CodTransaction tx, Reference revision) {
        var resource = tx.requireCurrent();
        for (var sync : TransactionSynchronizationManager.getSynchronizations())
            if (sync instanceof Pending pending && pending.resource() == resource
                    && pending.revision().equals(revision)) throw unavailable();
    }

    private record Entry(Receipt receipt, String action, UUID actor, String reason) {
        CashierShift shift() { return receipt.shift(); }
        boolean assignment() { return "ASSIGN".equals(action) || "REASSIGN".equals(action); }
        @Override public String toString() { return "ShiftEntry[redacted]"; }
    }

    Receipt assign(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier, UUID key,
                   Instant start, Instant end) {
        return execute(proof, Action.ASSIGN, manager, station, cashier, key, null, null, start, end, null);
    }

    Receipt reassign(CashierShiftAccess proof, UUID manager, UUID station, UUID replacement, UUID key,
                     Reference shift, Reference assignment, String reason) {
        return execute(proof, Action.REASSIGN, manager, station, replacement, key,
                shift, assignment, null, null, reason);
    }

    Receipt open(CashierShiftAccess proof, UUID cashier, UUID station, UUID key,
                 Reference shift, Reference assignment) {
        return execute(proof, Action.OPEN, cashier, station, cashier, key, shift, assignment, null, null, null);
    }

    Receipt recoverAssignment(CashierShiftAccess proof, UUID manager, UUID station, UUID cashier, UUID key,
                              Instant start, Instant end) {
        return recover(proof, Action.ASSIGN, manager, station, cashier, key, null, null, start, end, null);
    }

    Receipt recoverReassignment(CashierShiftAccess proof, UUID manager, UUID station, UUID replacement, UUID key,
                                Reference shift, Reference assignment, String reason) {
        return recover(proof, Action.REASSIGN, manager, station, replacement, key, shift, assignment, null, null, reason);
    }

    Receipt recoverOpening(CashierShiftAccess proof, UUID cashier, UUID station, UUID key,
                           Reference shift, Reference assignment) {
        return recover(proof, Action.OPEN, cashier, station, cashier, key, shift, assignment, null, null, null);
    }

    private static void validate(CashierShiftAccess proof, Action action, UUID key, Reference shift,
                                 Reference assignment, Instant start, Instant end, String reason) {
        if (proof == null || key == null || key.equals(new UUID(0, 0))) throw unavailable();
        if (action == Action.ASSIGN) {
            if (start == null || end == null || start.getNano() % 1000 != 0 || end.getNano() % 1000 != 0)
                throw unavailable();
        } else if (shift == null || assignment == null || (action == Action.REASSIGN
                && (reason == null || !reason.matches("[A-Z][A-Z0-9_]*")))) throw unavailable();
    }

    /** Receipt lookup only. An unknown key cannot fall through to a write, even in a writable transaction. */
    private Receipt recover(CashierShiftAccess proof, Action action, UUID actor, UUID station, UUID cashier, UUID key,
                            Reference shift, Reference assignment, Instant start, Instant end, String reason) {
        var tx = new CodTransaction(source, false);
        validate(proof, action, key, shift, assignment, start, end, reason);
        proof.requireCurrent(tx.requireCurrent(), action, actor, station, cashier);
        tx.requireCurrent();
        var prior = originalKey(actor, key, station);
        if (prior.isEmpty() || (shift != null && !prior.getFirst().id().equals(shift.id()))) throw unavailable();
        var id = prior.getFirst().id();
        lock(jdbc, "shift", id);
        return original(tx, proof, action, actor, station, cashier, shift, assignment, start, end, reason,
                prior.getFirst(), history(station, id));
    }

    // V96 uses a single original key per actor across all shift commands.
    static void lockOriginalKey(JdbcTemplate jdbc, UUID actor, UUID key) {
        lock(jdbc, "shift-key", actor + "/" + key);
    }

    private List<Reference> originalKey(UUID actor, UUID key, UUID station) {
        lockOriginalKey(jdbc, actor, key);
        var prior = jdbc.query("""
                SELECT shift_id,revision FROM finance.cod_cashier_shift_revision
                WHERE environment=? AND actor_id=? AND original_key=? AND station_id=?
                """, (r,n) -> new Reference(r.getObject(1, UUID.class), r.getLong(2)),
                environment, actor, key, station);
        if (prior.size() > 1) throw unavailable();
        return prior;
    }

    private Receipt original(CodTransaction tx, CashierShiftAccess proof, Action action,
                             UUID actor, UUID station, UUID cashier, Reference shift, Reference assignment,
                             Instant start, Instant end, String reason, Reference prior, List<Entry> rows) {
        committed(tx, prior);
        int index = Math.toIntExact(prior.version() - 1);
        if (index < 0 || index >= rows.size() || (index == 0) != (action == Action.ASSIGN)) throw unavailable();
        var original = rows.get(index);
        if (!action.name().equals(original.action()) || !cashier.equals(original.shift().cashierId())
                || !Objects.equals(reason, original.reason())) throw unavailable();
        if (action == Action.ASSIGN) {
            if (!start.equals(original.shift().start()) || !end.equals(original.shift().end())) throw unavailable();
        } else requireBinding(rows.get(index - 1).shift(), shift, assignment);
        proof.requireDistinct(tx.requireCurrent(), action, actor, station, cashier,
                managers(rows.subList(0, index)));
        tx.requireCurrent();
        return original.receipt(); // Only the immutable original, never authority over the live shift.
    }

    private Receipt execute(CashierShiftAccess proof, Action action, UUID actor, UUID station, UUID cashier, UUID key,
                            Reference shift, Reference assignment, Instant start, Instant end, String reason) {
        var tx = new CodTransaction(source, true);
        var resource = tx.requireCurrent();
        try {
            validate(proof, action, key, shift, assignment, start, end, reason);
            proof.requireCurrent(resource, action, actor, station, cashier);
            tx.requireCurrent();
            var prior = originalKey(actor, key, station);
            UUID id;
            if (!prior.isEmpty()) id = prior.getFirst().id();
            else if (action == Action.ASSIGN) id = UUID.randomUUID();
            else {
                var ids = jdbc.query("""
                        SELECT shift_id FROM finance.cod_cashier_shift_revision
                        WHERE environment=? AND station_id=? AND shift_id=? AND revision=?
                          AND assignment_id=? AND assignment_version=?
                        """, (r,n) -> r.getObject(1, UUID.class), environment, station,
                        shift.id(), shift.version(), assignment.id(), assignment.version());
                if (ids.size() != 1) throw unavailable();
                id = ids.getFirst();
            }
            lock(jdbc, "shift", id);
            var rows = history(station, id);
            if (!prior.isEmpty()) return original(tx, proof, action, actor, station, cashier, shift, assignment,
                    start, end, reason, prior.getFirst(), rows);
            var actors = managers(rows);
            if (action == Action.ASSIGN) {
                if (!rows.isEmpty()) throw unavailable();
            } else requireBinding(rows.getLast().shift(), shift, assignment);
            proof.requireDistinct(tx.requireCurrent(), action, actor, station, cashier, actors);
            tx.requireCurrent();
            lock(jdbc, "cashier", cashier);
            var assignmentId = assignment == null ? UUID.randomUUID() : assignment.id();
            lock(jdbc, "assignment", assignmentId);
            var others = conflicts(cashier, id);
            var next = switch (action) {
                case ASSIGN -> CashierShift.assign(id, assignmentId, station, actor, cashier, start, end, now(), others);
                case REASSIGN -> rows.getLast().shift().reassign(shift, station, actor, cashier, reason,
                        now(), activity(id), actors, others);
                case OPEN -> rows.getLast().shift().openBy(shift, assignment, station, cashier, now(), actors);
                default -> throw unavailable();
            };
            if (action == Action.OPEN) next.requireNoConflict(others);
            proof.requireCurrent(tx.requireCurrent(), action, actor, station, cashier);
            tx.requireCurrent();
            var audit = UUID.randomUUID();
            TransactionSynchronizationManager.registerSynchronization(new Pending(resource, next.shift()));
            var stamp = jdbc.queryForObject("""
                    INSERT INTO finance.cod_cashier_shift_revision
                      (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,
                       starts_at,ends_at,closed,actor_id,original_key,audit_id,shift_action,change_reason_code)
                    VALUES (?,?,?,?,?,?,?,?,?,false,?,?,?,?,?) RETURNING recorded_at
                    """, (r,n) -> r.getTimestamp(1).toInstant(), id, next.shift().version(), environment, station,
                    cashier, assignmentId, next.assignment().version(), Timestamp.from(next.start()),
                    Timestamp.from(next.end()), actor, key, audit, action.name(), reason);
            var receipt = new Receipt(next, audit, stamp);
            proof.requireDistinct(tx.requireCurrent(), action, actor, station, cashier, actors);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    var current = history(station, id);
                    if (!current.getLast().receipt().equals(receipt)
                            || !rows.equals(current.subList(0, current.size() - 1))
                            || !now().isBefore(next.end())) throw unavailable();
                }
            });
            return receipt;
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        }
    }

    CashierShift openingDesk(CashierShiftAccess proof, UUID cashier, UUID station) {
        var tx = new CodTransaction(source, false);
        var resource = tx.requireCurrent();
        proof.requireCurrent(resource, Action.OPEN, cashier, station, cashier);
        tx.requireCurrent();
        var before = JdbcCashierRemittanceReads.candidate(jdbc, environment, cashier, station);
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))",
                (r,n) -> 0, "finance.remittance/v1/shift/" + before.shift().id());
        committed(tx, before.shift());
        var rows = history(station, before.shift().id());
        var desk = rows.getLast().shift();
        requireBinding(desk, before.shift(), before.assignment());
        if (!cashier.equals(desk.cashierId()) || desk.state() == State.CLOSED) throw unavailable();
        proof.requireDistinct(tx.requireCurrent(), Action.OPEN, cashier, station, cashier, managers(rows));
        tx.requireCurrent();
        class Current implements TransactionSynchronization {
            @Override public void beforeCommit(boolean readOnly) { verify(); }
            void verify() {
                tx.requireCurrent();
                if (!before.equals(JdbcCashierRemittanceReads.candidate(jdbc, environment, cashier, station)))
                    throw unavailable();
            }
        }
        var check = new Current();
        check.verify();
        TransactionSynchronizationManager.registerSynchronization(check);
        return desk;
    }

    JdbcRemittanceShifts.OpeningSource openings() {
        return (resource, env, locked) -> {
            var tx = new CodTransaction(source, false);
            if (tx.requireCurrent() != resource || !environment.equals(env)) throw unavailable();
            committed(tx, locked.shift());
            var rows = history(locked.stationId(), locked.shift().id());
            var last = rows.getLast();
            var managers = managers(rows);
            if (!last.shift().open() || !last.shift().cashierId().equals(last.actor())
                    || managers.isEmpty() || managers.contains(last.actor())) throw unavailable();
            requireBinding(last.shift(), locked.shift(), locked.assignment());
            return new JdbcRemittanceShifts.Opening(locked.shift(), locked.assignment(), locked.stationId(),
                    last.actor(), last.receipt().recordedAt(), last.receipt().audit(), managers);
        };
    }

    private static void requireBinding(CashierShift actual, Reference shift, Reference assignment) {
        if (!actual.shift().equals(shift) || !actual.assignment().equals(assignment)) throw unavailable();
    }

    private static final int PAGE_SIZE = 20;

    Page directory(UUID station, Optional<UUID> after) {
        // Include the boundary so a cursor belonging to another Station cannot skip a page.
        var tx = new CodTransaction(source,false);
        int offset = after.isPresent() ? 1 : 0;
        var rows = jdbc.query("""
                SELECT s.shift_id,s.revision,s.assignment_id,s.assignment_version,s.cashier_id,
                       s.starts_at,s.ends_at,s.shift_action,s.change_reason_code,s.recorded_at,
                       (NOT s.closed AND clock_timestamp()<s.ends_at AND NOT EXISTS (
                         SELECT FROM finance.cod_remittance_request r
                          WHERE r.environment=s.environment AND r.shift_id=s.shift_id))
                  FROM finance.cod_cashier_shift_revision s
                 WHERE s.environment=? AND s.station_id=? AND s.shift_id>=?
                   AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision n
                                    WHERE n.shift_id=s.shift_id AND n.revision>s.revision)
                 ORDER BY s.shift_id LIMIT ?
                """, (r,n) -> {
            var version = new Reference(r.getObject(1,UUID.class),r.getLong(2));
            committed(tx,version);
            JdbcRemittanceClosures.requireCommitted(tx.requireCurrent(),version);
            if (r.getString(8) == null) throw unavailable();
            return new Row(version, new Reference(r.getObject(3,UUID.class),r.getLong(4)),
                    r.getObject(5,UUID.class),r.getTimestamp(6).toInstant(),r.getTimestamp(7).toInstant(),
                    r.getString(8),r.getString(9),r.getTimestamp(10).toInstant(),r.getBoolean(11));
        },environment,station,after.orElse(new UUID(0,0)),PAGE_SIZE+offset+1);
        if (after.isPresent() && (rows.isEmpty() || !rows.getFirst().shift().id().equals(after.get()))) throw unavailable();
        var page = rows.subList(offset, Math.min(rows.size(), PAGE_SIZE+offset));
        return new Page(page, rows.size()>PAGE_SIZE+offset ? Optional.of(page.getLast().shift().id()) : Optional.empty());
    }

    List<Row> directoryHistory(UUID station, Reference current) {
        var rows = history(station, current.id());
        if (rows.isEmpty() || !rows.getLast().shift().shift().equals(current)) throw unavailable();
        var tx = new CodTransaction(source,false);
        return rows.stream().map(row -> {
            var shift = row.shift();
            committed(tx,shift.shift());
            JdbcRemittanceClosures.requireCommitted(tx.requireCurrent(),shift.shift());
            return new Row(shift.shift(),shift.assignment(),shift.cashierId(),shift.start(),shift.end(),
                    row.action(),row.reason(),row.receipt().recordedAt(),false);
        }).toList();
    }

    private static List<UUID> managers(List<Entry> rows) {
        return rows.stream().filter(Entry::assignment).map(Entry::actor).toList();
    }

    private List<Entry> history(UUID station, UUID id) {
        return jdbc.query("""
                SELECT revision,assignment_id,assignment_version,cashier_id,starts_at,ends_at,
                       shift_action,actor_id,audit_id,recorded_at,change_reason_code
                FROM finance.cod_cashier_shift_revision WHERE environment=? AND station_id=? AND shift_id=?
                ORDER BY revision
                """, (r,n) -> {
            var action = r.getString("shift_action");
            if (action == null || r.getLong(1) != n + 1L) throw unavailable();
            var state = switch (action) {
                case "ASSIGN", "REASSIGN" -> State.ASSIGNED;
                case "OPEN" -> State.OPEN;
                case "CLOSE" -> State.CLOSED;
                default -> throw unavailable();
            };
            var shift = new CashierShift(new Reference(id, n + 1L),
                    new Reference(r.getObject(2, UUID.class), r.getLong(3)), station, r.getObject(4, UUID.class),
                    r.getTimestamp(5).toInstant(), r.getTimestamp(6).toInstant(), state);
            return new Entry(new Receipt(shift, r.getObject(9, UUID.class), r.getTimestamp(10).toInstant()),
                    action, r.getObject(8, UUID.class), r.getString(11));
        }, environment, station, id);
    }

    private List<CashierShift> conflicts(UUID cashier, UUID id) {
        return jdbc.query("""
                SELECT shift_id,revision,assignment_id,assignment_version,station_id,starts_at,ends_at
                FROM finance.cod_cashier_shift_revision s
                WHERE environment=? AND cashier_id=? AND shift_id<>? AND NOT closed AND ends_at>clock_timestamp()
                  AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision n
                                  WHERE n.shift_id=s.shift_id AND n.revision>s.revision)
                """, (r,n) -> new CashierShift(new Reference(r.getObject(1, UUID.class), r.getLong(2)),
                new Reference(r.getObject(3, UUID.class), r.getLong(4)), r.getObject(5, UUID.class), cashier,
                r.getTimestamp(6).toInstant(), r.getTimestamp(7).toInstant(), State.ASSIGNED), environment, cashier, id);
    }

    private CashierShift.Activity activity(UUID id) {
        // Every V96 receipt, count and close item requires a remittance request.
        var any = jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM finance.cod_remittance_request WHERE environment=? AND shift_id=?)
                """, Boolean.class, environment, id);
        return Boolean.FALSE.equals(any) ? CashierShift.Activity.VERIFIED_EMPTY : CashierShift.Activity.PRESENT;
    }

    private static void lock(JdbcTemplate jdbc, String kind, Object binding) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (r,n) -> 0, "finance.remittance/v1/" + kind + "/" + binding);
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (r,n) -> r.getTimestamp(1).toInstant());
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_SHIFT_COMMAND_UNAVAILABLE");
    }
}
