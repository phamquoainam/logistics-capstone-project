package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Shift predicate only. No issuer, collection approval, payment posting or HTTP binding. */
final class JdbcRemittanceShifts {
    /**
     * Finance-owned lookup under the shift lock. Resolve an explicit OPEN by the assigned
     * Cashier and verify all assigning identities. Keep private guards through commit.
     * No derivation from closed=false, caller flags or a previously returned admission.
     */
    @FunctionalInterface
    interface OpeningSource {
        Opening requireCurrent(Object resource, String environment, CashierShift locked);
    }

    record Opening(Reference shift, Reference assignment, UUID stationId, UUID openedBy,
                   Instant openedAt, UUID auditId, List<UUID> managers) {
        Opening { managers = List.copyOf(managers); }

        Opening(Reference shift, Reference assignment, UUID stationId, UUID openedBy,
                Instant openedAt, UUID auditId) {
            this(shift, assignment, stationId, openedBy, openedAt, auditId, List.of());
        }

        @Override public String toString() { return "CashierOpening[redacted]"; }
    }

    static final OpeningSource MISSING_OPENING = (resource, env, locked) -> { throw unavailable(); };

    private final OpeningSource openings;
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    JdbcRemittanceShifts(DataSource source, String environment, OpeningSource openings) {
        this.openings = java.util.Objects.requireNonNull(openings);
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw unavailable();
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    CashierShift forCourierReview(RemittanceAccess access, UUID courier, UUID station,
                                  Reference shift, Reference assignment) {
        return lock(access, Action.COURIER_HISTORY, courier, station, shift, assignment, null, null, null);
    }

    CashierShift forSubmission(RemittanceAccess access, UUID courier, Selection selection) {
        if (selection == null || courier == null || !courier.equals(selection.courierId())) throw unavailable();
        return lock(access, Action.SUBMIT, courier, selection.stationId(),
                new Reference(selection.shiftId(), selection.shiftVersion()),
                new Reference(selection.shiftAssignmentId(), selection.shiftAssignmentVersion()), null, null, null);
    }

    /** Request scope must be loaded by Finance from the original request. */
    CashierShift forCount(RemittanceAccess access, CashierShiftAccess authority, UUID cashier, Scope scope,
                          UUID countKey) {
        if (scope == null || scope.courierId().equals(cashier)) throw unavailable();
        return lock(access, Action.COUNT, cashier, scope.stationId(), scope.shift(), scope.assignment(),
                scope, countKey, authority);
    }

    CashierShift forJournal(RemittanceAccess access, UUID cashier, UUID station, Reference shift, Reference assignment) {
        return lock(access, Action.CASHIER_HISTORY, cashier, station, shift, assignment, null, null, null);
    }

    CashierShift forPreview(RemittanceAccess access, UUID cashier, Scope scope, CashierShiftAccess staff) {
        if (scope == null || scope.courierId().equals(cashier)) throw unavailable();
        return lock(access, Action.CASHIER_HISTORY, cashier, scope.stationId(),
                scope.shift(), scope.assignment(), scope, null, staff);
    }

    CashierShift forHolder(RemittanceAccess access, Action action, UUID actor, UUID station,
                           Reference shift, Reference assignment) {
        if (action != Action.CLOSE && action != Action.SUBMIT) throw unavailable();
        return lock(access, action, actor, station, shift, assignment, null, null, null);
    }

    CashierShift forClose(RemittanceAccess access, UUID cashier, UUID station, Reference shift,
                          Reference assignment, UUID closeKey) {
        if (closeKey == null || closeKey.equals(new UUID(0, 0))) throw unavailable();
        return lock(access, Action.CLOSE, cashier, station, shift, assignment, null, closeKey, null);
    }

    private CashierShift lock(RemittanceAccess access, Action action, UUID actor, UUID station,
                              Reference shift, Reference assignment, Scope request, UUID operationKey,
                              CashierShiftAccess authority) {
        boolean preview = action == Action.CASHIER_HISTORY || action == Action.COURIER_HISTORY;
        var tx = new CodTransaction(source, !preview);
        var holder = tx.requireCurrent();
        try {
            action.requireScope(holder, access, actor, station);
            if (action == Action.COUNT) {
                if (authority == null) throw new SecurityException("COD_SHIFT_ACCESS_REQUIRED");
                authority.requireCurrent(tx.requireCurrent(), CashierShiftAccess.Action.COUNT, actor, station, actor);
            }
            tx.requireCurrent();
            if (shift == null || assignment == null) throw unavailable();
            // Derive the advisory key only from a row in the admitted Station.
            var ids = jdbc.query("""
                    SELECT shift_id FROM finance.cod_cashier_shift_revision
                    WHERE environment=? AND station_id=? AND shift_id=? AND revision=?
                      AND assignment_id=? AND assignment_version=? AND NOT closed
                    """, (r, n) -> r.getObject(1, UUID.class), environment, station, shift.id(),
                    shift.version(), assignment.id(), assignment.version());
            if (ids.size() != 1) throw unavailable();
            jdbc.query(preview
                    ? "SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))"
                    : "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                    (r, n) -> 0, "finance.remittance/v1/shift/" + ids.getFirst());
            // New READ_COMMITTED statement after waiting. Never trust the pre-lock snapshot.
            var candidate = current(tx, station, shift.id());
            boolean correctActor = action == Action.SUBMIT || action == Action.COURIER_HISTORY
                    ? !candidate.cashierId().equals(actor) : candidate.cashierId().equals(actor);
            if (!correctActor || !candidate.shift().equals(shift) || !candidate.assignment().equals(assignment)
                    || candidate.state() == CashierShift.State.CLOSED) throw unavailable();
            var current = requireOpened(tx, candidate, authority);
            if (action == Action.CLOSE || (action == Action.CASHIER_HISTORY && request == null))
                JdbcRemittanceRequests.requireCommittedJournal(tx.requireCurrent(), shift.id());
            if (request != null) requirePendingOrSameKey(request, operationKey);
            if (request != null && authority != null) {
                authority.requireDistinctSubmitter(tx.requireCurrent(), station, actor, request.courierId());
                tx.requireCurrent();
            }
            action.requireScope(tx.requireCurrent(), access, actor, station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    var latest = current(tx, station, shift.id());
                    if (action != Action.CLOSE || operationKey == null) {
                        if (!candidate.equals(latest)) throw unavailable();
                        if (preview && request != null) requirePendingOrSameKey(request, null);
                    } else {
                        requireOwnClose(current, latest, operationKey);
                    }
                }
            });
            return current;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private CashierShift requireOpened(CodTransaction tx, CashierShift locked, CashierShiftAccess authority) {
        var opening = openings.requireCurrent(tx.requireCurrent(), environment, locked);
        tx.requireCurrent();
        var observed = jdbc.queryForObject("SELECT clock_timestamp()", (r, n) -> r.getTimestamp(1).toInstant());
        if (opening == null || locked.state() != CashierShift.State.ASSIGNED || !locked.shift().equals(opening.shift())
                || !locked.assignment().equals(opening.assignment())
                || !locked.stationId().equals(opening.stationId()) || !locked.cashierId().equals(opening.openedBy())
                || opening.openedAt() == null || opening.openedAt().isBefore(locked.start())
                || !opening.openedAt().isBefore(locked.end()) || opening.openedAt().isAfter(observed)
                || opening.auditId() == null || new UUID(0, 0).equals(opening.auditId())) throw unavailable();
        if (authority != null) {
            if (opening.managers().isEmpty() || opening.managers().contains(locked.cashierId())) throw unavailable();
            authority.requireDistinct(tx.requireCurrent(), CashierShiftAccess.Action.COUNT, locked.cashierId(),
                    locked.stationId(), locked.cashierId(), opening.managers());
            tx.requireCurrent();
        }
        return new CashierShift(locked.shift(), locked.assignment(), locked.stationId(), locked.cashierId(),
                locked.start(), locked.end(), CashierShift.State.OPEN);
    }

    private CashierShift current(CodTransaction tx, UUID station, UUID shift) {
        tx.requireCurrent();
        var rows = jdbc.query("""
                SELECT revision,assignment_id,assignment_version,cashier_id,starts_at,ends_at,closed,
                       clock_timestamp() AS observed
                FROM finance.cod_cashier_shift_revision
                WHERE environment=? AND station_id=? AND shift_id=? ORDER BY revision DESC LIMIT 1
                """, (r, n) -> {
            Instant start = r.getTimestamp("starts_at").toInstant();
            Instant end = r.getTimestamp("ends_at").toInstant();
            Instant now = r.getTimestamp("observed").toInstant();
            if (now.isBefore(start) || !now.isBefore(end)) throw unavailable();
            return new CashierShift(new Reference(shift, r.getLong("revision")),
                    new Reference(r.getObject("assignment_id", UUID.class), r.getLong("assignment_version")),
                    station, r.getObject("cashier_id", UUID.class), start, end,
                    r.getBoolean("closed") ? CashierShift.State.CLOSED : CashierShift.State.ASSIGNED);
        }, environment, station, shift);
        if (rows.size() != 1) throw unavailable();
        return rows.getFirst();
    }

    private void requirePendingOrSameKey(Scope scope, UUID countKey) {
        var matched = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM finance.cod_remittance_request r
                 WHERE r.environment=? AND r.id=? AND r.courier_id=? AND r.shift_id=? AND r.shift_version=?
                   AND NOT EXISTS (SELECT 1 FROM finance.cod_count_receipt c WHERE c.request_id=r.id
                                   AND c.original_key IS DISTINCT FROM ?::uuid))
                """, Boolean.class, environment, scope.request().id(), scope.courierId(),
                scope.shift().id(), scope.shift().version(), countKey);
        if (!Boolean.TRUE.equals(matched)) throw unavailable();
    }

    private void requireOwnClose(CashierShift before, CashierShift after, UUID key) {
        var next = new Reference(before.shift().id(), Math.incrementExact(before.shift().version()));
        if (!new CashierShift(next, before.assignment(), before.stationId(), before.cashierId(),
                before.start(), before.end(), false).equals(after)) throw unavailable();
        var matched = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision
                 WHERE environment=? AND shift_id=? AND revision=? AND actor_id=? AND original_key=?
                   AND xmin=pg_catalog.pg_current_xact_id_if_assigned()::xid)
                """, Boolean.class, environment, next.id(), next.version(), before.cashierId(), key);
        if (!Boolean.TRUE.equals(matched)) throw unavailable();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_SHIFT_UNAVAILABLE");
    }
}
