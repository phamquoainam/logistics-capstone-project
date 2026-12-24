package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CourierRemittanceSelections;
import com.elogistic.backend.finance.api.CourierRemittanceSubmissions;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Discover only the caller's own unclaimed V91 receipts under an explicitly selected open shift. */
public final class JdbcCourierRemittanceSelections implements CourierRemittanceSelections {
    private final DataSource source;
    private final String environment;
    private final JdbcTemplate jdbc;
    private final JdbcRemittanceShifts shifts;
    private final CourierRemittanceSubmissions submissions;

    public JdbcCourierRemittanceSelections(DataSource source, String environment, CourierRemittanceSubmissions submissions) {
        this.source = source;
        this.environment = environment;
        this.submissions = java.util.Objects.requireNonNull(submissions);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        shifts = new JdbcRemittanceShifts(source, environment,
                new JdbcCashierShiftCommands(source, environment).openings());
    }

    @Override public Page select(RemittanceAccess access, UUID courier, UUID station,
                                 Optional<Choice> selected, Optional<UUID> after) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            Action.SUBMIT.requireScope(holder, access, courier, station);
            tx.requireCurrent();
            var page = selected.isEmpty() ? openShifts(tx, access, courier, station, after)
                    : collections(tx, access, courier, station, selected.get(), after);
            Action.SUBMIT.requireScope(tx.requireCurrent(), access, courier, station);
            tx.requireCurrent();
            return page;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private OpenShift opening(RemittanceAccess access, UUID courier, UUID station, Choice choice) {
        var shift = shifts.forCourierReview(access, courier, station, choice.shift(), choice.assignment());
        return new OpenShift(choice, shift.start(), shift.end());
    }

    private Page openShifts(CodTransaction tx, RemittanceAccess access, UUID courier, UUID station,
                            Optional<UUID> after) {
        var rows = stable(tx, () -> jdbc.query("""
                SELECT s.shift_id,s.revision,s.assignment_id,s.assignment_version
                  FROM finance.cod_cashier_shift_revision s
                 WHERE s.environment=? AND s.station_id=? AND s.cashier_id<>?
                   AND s.shift_action='OPEN' AND NOT s.closed
                   AND s.starts_at<=statement_timestamp() AND s.ends_at>statement_timestamp()
                   AND NOT EXISTS (SELECT FROM finance.cod_cashier_shift_revision n
                                    WHERE n.shift_id=s.shift_id AND n.revision>s.revision)
                   AND (?::uuid IS NULL OR s.shift_id>=?::uuid)
                 ORDER BY s.shift_id LIMIT ?
                """, (r,n) -> new Choice(new Reference(r.getObject(1, UUID.class), r.getLong(2)),
                        new Reference(r.getObject(3, UUID.class), r.getLong(4))),
                environment, station, courier, after.orElse(null), after.orElse(null), PAGE_SIZE + 2));
        var slice = slice(rows, after, c -> c.shift().id());
        var choices = slice.entries().stream().map(c -> opening(access, courier, station, c)).toList();
        return new Page(choices, List.of(), slice.next());
    }

    private Page collections(CodTransaction tx, RemittanceAccess access, UUID courier, UUID station,
                             Choice selected, Optional<UUID> after) {
        var shift = opening(access, courier, station, selected);
        var rows = stable(tx, () -> jdbc.query("""
                SELECT c.id FROM finance.cod_collection c
                 WHERE c.environment=? AND c.courier_id=? AND c.cash_confirmed AND c.method='SIMULATED_CASH'
                   AND c.collected_at<=statement_timestamp()
                   AND NOT EXISTS (SELECT FROM finance.cod_remittance_item i WHERE i.collection_id=c.id)
                   AND (?::uuid IS NULL OR c.id>=?::uuid)
                 ORDER BY c.id LIMIT ?
                """, (r,n) -> r.getObject(1, UUID.class), environment, courier,
                after.orElse(null), after.orElse(null), PAGE_SIZE + 2));
        var slice = slice(rows, after, Function.identity());
        var ids = slice.entries();
        if (!ids.isEmpty()) {
            // Reuse review's V91 locks, Orders/POD evidence and unused-item check. Discard all amounts.
            var amounts = submissions.review(access, courier, station, selected.shift(), selected.assignment(), ids);
            var remaining = new HashSet<>(ids);
            for (var line : amounts) {
                if (!remaining.remove(line.collectionId()) || line.assignmentVersion() <= 0 || line.dueVnd() <= 0)
                    throw unavailable();
            }
            if (!remaining.isEmpty()) throw unavailable();
        }
        return new Page(List.of(shift), ids, slice.next());
    }

    /** Re-read even empty pages and lookahead rows. Do not retain an expired public callback. */
    private static <T> List<T> stable(CodTransaction tx, Supplier<List<T>> read) {
        tx.requireCurrent();
        var rows = List.copyOf(read.get());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                tx.requireCurrent();
                if (!rows.equals(read.get())) throw unavailable();
            }
        });
        return rows;
    }

    private record Slice<T>(List<T> entries, Optional<UUID> next) {}

    /** The cursor must still be a member of this scoped query. Never silently skip a stale anchor. */
    private static <T> Slice<T> slice(List<T> rows, Optional<UUID> after, Function<T, UUID> id) {
        if (after.isPresent() && (rows.isEmpty() || !after.get().equals(id.apply(rows.getFirst()))))
            throw unavailable();
        int first = after.isPresent() ? 1 : 0;
        int end = Math.min(rows.size(), first + PAGE_SIZE);
        var entries = List.copyOf(rows.subList(first, end));
        return new Slice<>(entries, end == rows.size() ? Optional.empty() : Optional.of(id.apply(entries.getLast())));
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("REMITTANCE_SELECTION_UNAVAILABLE");
    }
}
