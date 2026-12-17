package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierRemittanceHistory;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CashierDenominations;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import com.elogistic.backend.finance.internal.domain.CodCollectionCheck.Count;
import java.time.Instant;
import java.util.HashMap;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal V96 lookup only. No bean, HTTP route, authorization issuer or submission fallback. */
public final class JdbcRemittanceRequests implements CourierRemittanceHistory {
    // Mark the exact write before executing it. Writer readback is private to this transaction.
    // A recovery or history read must not expose these temporary receipts.
    private record Posting(Object resource, UUID shift, UUID request, UUID count) implements TransactionSynchronization {
        @Override public String toString() { return "RemittancePosting[redacted]"; }
    }

    static void stage(Object resource, UUID shift, UUID request, UUID count) {
        TransactionSynchronizationManager.registerSynchronization(new Posting(resource, shift, request, count));
    }

    // The journal and closing review include totals for the whole shift, even on an empty page.
    static void requireCommittedJournal(Object resource, UUID shift) {
        for (var sync : TransactionSynchronizationManager.getSynchronizations())
            if (sync instanceof Posting posting && posting.resource() == resource && posting.shift().equals(shift))
                throw unavailable();
    }

    static void committed(Object resource, UUID request, boolean includeCount) {
        for (var pending : TransactionSynchronizationManager.getSynchronizations()) {
            if (pending instanceof Posting write && write.resource() == resource && write.request().equals(request)
                    && (includeCount || write.count() == null)) throw unavailable();
        }
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcRemittanceRequests(DataSource source, String environment) {
        if (!"TEST".equals(environment) && !"LOCAL".equals(environment)) throw unavailable();
        this.source = source;
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.environment = environment;
    }

    /** Deliberately joins the original shift revision, including after the desk closed. */
    private List<Row> original(UUID courier, UUID station, UUID key) {
        return jdbc.query("""
            SELECT r.id,r.item_count,r.shift_id,r.shift_version,s.assignment_id,s.assignment_version,
                   i.collection_id,i.delivery_assignment_version,i.due_vnd,i.declared_vnd
              FROM finance.cod_remittance_request r
              JOIN finance.cod_cashier_shift_revision s
                ON (s.shift_id,s.revision,s.environment)=(r.shift_id,r.shift_version,r.environment)
              JOIN finance.cod_remittance_item i ON i.request_id=r.id
             WHERE r.environment=? AND r.courier_id=? AND r.original_key=? AND s.station_id=?
             ORDER BY i.collection_id
            """, (rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getInt(2), rs.getObject(3, UUID.class),
                rs.getLong(4), rs.getObject(5, UUID.class), rs.getLong(6),
                new Due(rs.getObject(7, UUID.class), rs.getLong(8), rs.getLong(9)), rs.getLong(10)),
                environment, courier, key, station);
    }

    UUID recover(RemittanceAccess access, UUID originalKey, Selection reviewed, List<Declaration> submitted) {
        return verifySubmission(access, originalKey, reviewed, submitted, null);
    }

    UUID verifySubmission(RemittanceAccess access, UUID originalKey, Selection reviewed, List<Declaration> submitted,
                          UUID inserted) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            if (originalKey == null || originalKey.equals(new UUID(0, 0)) || reviewed == null || access == null)
                throw unavailable();
            var courier = reviewed.courierId();
            var station = reviewed.stationId();
            if (courier == null || station == null || courier.equals(new UUID(0, 0))
                    || station.equals(new UUID(0, 0))) throw unavailable();
            Action.COURIER_HISTORY.requireScope(holder, access, courier, station);
            tx.requireCurrent();
            var rows = original(courier, station, originalKey);
            if (rows.isEmpty() || rows.getFirst().size() != rows.size()) throw unavailable();
            var header = rows.getFirst();
            if (inserted == null) committed(holder, header.request(), false);
            else requireStaged(holder, reviewed.shiftId(), header.request(), null, inserted);
            var stored = new Selection(courier, station, header.shift(), header.version(), header.assignment(),
                    header.assignmentVersion(), rows.stream().map(Row::due).toList());
            CourierRemittanceReview.requireOriginalLines(reviewed, submitted, stored, rows.stream()
                    .map(r -> new Declaration(r.due().collectionId(), r.declared())).toList());
            Action.COURIER_HISTORY.requireScope(tx.requireCurrent(), access, courier, station);
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!rows.equals(original(courier, station, originalKey))) throw unavailable();
                }
            });
            return header.request();
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    /** Own original receipt only. An absent count is pending, never a zero or a new demand for cash. */
    record CourierReceipt(UUID requestId, Instant submittedAt, Selection reviewed, List<ReceiptLine> lines) {
        CourierReceipt { lines = List.copyOf(lines); }
        @Override public String toString() { return "CourierReceipt[redacted]"; }
    }

    /** Only the issuing workflow supplies actor and Station. Do not return the internal selection. */
    static Selection selection(UUID courier, UUID station, Original original) {
        var shift = original.shift();
        var desk = original.shiftAssignment();
        return new Selection(courier, station, shift.id(), shift.version(), desk.id(), desk.version(),
                original.items().stream().map(i -> new Due(i.collectionId(), i.assignmentVersion(), i.dueVnd())).toList());
    }

    static List<Declaration> declarations(Original original) {
        return original.items().stream().map(i -> new Declaration(i.collectionId(), i.declaredVnd())).toList();
    }

    @Override public Receipt lookup(RemittanceAccess access, UUID courier, UUID station, UUID originalKey,
                                    Original original) {
        if (original == null) throw unavailable();
        var reviewed = selection(courier, station, original);
        var declared = declarations(original);
        var result = history(access, originalKey, reviewed, declared);
        return new Receipt(result.requestId(), result.submittedAt(), result.lines());
    }

    CourierReceipt history(RemittanceAccess access, UUID originalKey, Selection reviewed, List<Declaration> submitted) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            var request = recover(access, originalKey, reviewed, submitted);
            // The scope and original command have been authenticated. Serialize with COUNT and CLOSE
            // without imposing the current open revision on an immutable historical receipt.
            jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))",
                    (r, n) -> 0, "finance.remittance/v1/shift/" + reviewed.shiftId());
            Action.COURIER_HISTORY.requireScope(tx.requireCurrent(), access, reviewed.courierId(), reviewed.stationId());
            committed(holder, request, true);
            var result = readReceipt(request, reviewed);
            Action.COURIER_HISTORY.requireScope(tx.requireCurrent(), access, reviewed.courierId(), reviewed.stationId());
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!result.equals(readReceipt(request, reviewed))) throw unavailable();
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Entry(Instant submittedAt, ReceiptLine line) {}

    CourierReceipt readReceipt(UUID request, Selection reviewed) {
        var rows = jdbc.query("""
                SELECT r.recorded_at submitted,i.collection_id,i.due_vnd,i.declared_vnd,
                       c.id receipt,c.recorded_at counted,c.environment=cash.environment AND
                       c.cashier_id=cash.cashier_id AND c.policy_version='SIMULATED_VND_1' valid,
                       k.collection_id counted_item,k.counted_vnd,k.accepted_vnd,k.outstanding_vnd,k.excess_vnd,
                       k.discrepancy_id IS NOT NULL discrepancy
                  FROM finance.cod_remittance_request r
                  JOIN finance.cod_cashier_shift_revision cash
                    ON (cash.shift_id,cash.revision,cash.environment)=(r.shift_id,r.shift_version,r.environment)
                  JOIN finance.cod_remittance_item i ON i.request_id=r.id
                  LEFT JOIN finance.cod_count_receipt c ON c.request_id=r.id
                  LEFT JOIN finance.cod_count_item k ON (k.request_id,k.collection_id)=(r.id,i.collection_id)
                 WHERE r.id=? AND r.environment=? AND r.courier_id=? AND cash.station_id=?
                 ORDER BY i.collection_id
                """, (rs, n) -> {
            var submitted = rs.getTimestamp("submitted").toInstant();
            var collection = rs.getObject("collection_id", UUID.class);
            var declared = rs.getLong("declared_vnd");
            var receipt = rs.getObject("receipt", UUID.class);
            var item = rs.getObject("counted_item", UUID.class);
            if ((receipt == null) != (item == null)) throw unavailable();
            if (receipt == null) return new Entry(submitted, new ReceiptLine(collection, declared, Optional.empty()));
            var counted = rs.getTimestamp("counted").toInstant();
            var comparison = new Count(rs.getLong("due_vnd"), rs.getLong("counted_vnd"));
            long accepted = rs.getLong("accepted_vnd");
            boolean discrepancy = comparison.discrepancy() || comparison.countedVnd() != declared;
            if (!rs.getBoolean("valid") || counted.isBefore(submitted)
                    || accepted != comparison.dueVnd() - comparison.outstandingVnd()
                    || comparison.outstandingVnd() != rs.getLong("outstanding_vnd")
                    || comparison.unallocatedVnd() != rs.getLong("excess_vnd")
                    || discrepancy != rs.getBoolean("discrepancy")) throw unavailable();
            return new Entry(submitted, new ReceiptLine(collection, declared,
                    Optional.of(new Allocation(receipt, counted, comparison.countedVnd(), accepted,
                            comparison.outstandingVnd(), comparison.unallocatedVnd(), discrepancy))));
        }, request, environment, reviewed.courierId(), reviewed.stationId());
        if (rows.isEmpty() || rows.size() != reviewed.items().size()) throw unavailable();
        var lines = rows.stream().map(Entry::line).sorted(java.util.Comparator.comparing(ReceiptLine::collectionId)).toList();
        for (int i = 0; i < lines.size(); i++)
            if (!lines.get(i).collectionId().equals(reviewed.items().get(i).collectionId())) throw unavailable();
        return new CourierReceipt(request, rows.getFirst().submittedAt(), reviewed, lines);
    }

    private record Row(UUID request, int size, UUID shift, long version, UUID assignment,
                       long assignmentVersion, Due due, long declared) {
        @Override public String toString() { return "RemittanceItem[redacted]"; }
    }

    private record CountLine(UUID receipt, int size, Due original, long counted, List<Long> quantities) {
        @Override public String toString() { return "CountReceiptLine[redacted]"; }
    }

    private List<CountLine> counted(UUID cashier, UUID key, UUID request, Selection scope, String version) {
        return jdbc.query("""
            SELECT c.id,r.item_count,i.collection_id,i.counted_vnd,i.quantities,o.delivery_assignment_version,o.due_vnd
              FROM finance.cod_count_receipt c
              JOIN finance.cod_remittance_request r ON r.id=c.request_id AND r.environment=c.environment
              JOIN finance.cod_cashier_shift_revision s
                ON (s.shift_id,s.revision,s.environment)=(r.shift_id,r.shift_version,r.environment)
              JOIN finance.cod_count_item i ON i.request_id=c.request_id
              JOIN finance.cod_remittance_item o
                ON (o.request_id,o.collection_id)=(i.request_id,i.collection_id)
             WHERE c.environment=? AND c.cashier_id=? AND c.original_key=? AND c.policy_version=?
               AND s.cashier_id=c.cashier_id AND s.station_id=? AND s.shift_id=? AND s.revision=?
               AND s.assignment_id=? AND s.assignment_version=? AND r.id=? AND r.courier_id=?
             ORDER BY i.collection_id
            """, (rs, n) -> {
                var values = rs.getArray(5);
                try {
                    return new CountLine(rs.getObject(1, UUID.class), rs.getInt(2),
                            new Due(rs.getObject(3, UUID.class), rs.getLong(6), rs.getLong(7)),
                            rs.getLong(4), List.of((Long[]) values.getArray()));
                } finally {
                    values.free();
                }
            }, environment, cashier, key, version, scope.stationId(), scope.shiftId(), scope.shiftVersion(),
                scope.shiftAssignmentId(), scope.shiftAssignmentVersion(), request, scope.courierId());
    }

    /** Returns only the matching receipt id. Never restarts a count or changes the closed shift. */
    UUID recoverCount(RemittanceAccess access, UUID cashier, UUID key, UUID request, Selection scope,
                      String policyVersion, List<Observed> submitted) {
        return verifyCount(access, cashier, key, request, scope, policyVersion, submitted, null);
    }

    UUID verifyCount(RemittanceAccess access, UUID cashier, UUID key, UUID request, Selection scope,
                     String policyVersion, List<Observed> submitted, UUID inserted) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            if (access == null || cashier == null || cashier.equals(new UUID(0, 0)) || key == null
                    || key.equals(new UUID(0, 0)) || scope == null || cashier.equals(scope.courierId())
                    || request == null || request.equals(new UUID(0, 0)) || submitted == null || submitted.isEmpty()) throw unavailable();
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, scope.stationId());
            var policy = CashierDenominations.require(environment, policyVersion);
            tx.requireCurrent();
            var rows = counted(cashier, key, request, scope, policyVersion);
            if (rows.isEmpty() || rows.size() != rows.getFirst().size()) throw unavailable();
            if (inserted == null) committed(holder, request, true);
            else requireStaged(holder, scope.shiftId(), request, rows.getFirst().receipt(), inserted);
            if (!scope.items().equals(rows.stream().map(CountLine::original)
                    .sorted(java.util.Comparator.comparing(Due::collectionId)).toList())) throw conflict();
            var counts = new HashMap<UUID, Observed>();
            for (var item : submitted) {
                if (item == null || counts.putIfAbsent(item.collectionId(), item) != null) throw conflict();
            }
            for (var line : rows) {
                var count = counts.remove(line.original().collectionId());
                if (count == null || count.countedVnd() != line.counted()
                        || !policy.quantities(count).equals(line.quantities())) throw conflict();
            }
            if (!counts.isEmpty()) throw conflict();
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, scope.stationId());
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!rows.equals(counted(cashier, key, request, scope, policyVersion))) throw unavailable();
                }
            });
            return rows.getFirst().receipt();
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static void requireStaged(Object resource, UUID shift, UUID request, UUID receipt, UUID inserted) {
        if (!inserted.equals(receipt == null ? request : receipt)
                || !TransactionSynchronizationManager.getSynchronizations().contains(new Posting(resource, shift, request, receipt)))
            throw unavailable();
    }

    private static IllegalArgumentException conflict() {
        return new IllegalArgumentException("COD_COUNT_RECEIPT_CONFLICT");
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_REMITTANCE_RECEIPT_UNAVAILABLE");
    }
}
