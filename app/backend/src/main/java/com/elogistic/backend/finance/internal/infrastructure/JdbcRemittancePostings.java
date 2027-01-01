package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.api.CashierShiftAccess;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.internal.domain.CashierCountReview;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Observed;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Outstanding;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import com.elogistic.backend.finance.internal.domain.CashierDenominations;

import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Balance;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Declaration;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Due;
import com.elogistic.backend.finance.internal.domain.CourierRemittanceReview.Selection;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.jdbc.core.JdbcTemplate;

/** Internal V96 operations only. No HTTP exposure, implicit retry, reconciliation or payout. */
final class JdbcRemittancePostings {
    /**
     * Finance-issued evidence for the exact collection, including original assignment and POD set.
     * The issuer must retain private checks through commit. Never deserialize a Recorded from input.
     */
    @FunctionalInterface
    interface CollectionProof {
        Recorded requireOriginal(Object resource, UUID courier, UUID collection);
    }

    /** Positive read only. Never accepted as a command or persisted in Selection. */
    record SubmissionAdmission(UUID courierId, UUID stationId, UUID shiftId, long shiftVersion,
                               UUID shiftAssignmentId, long shiftAssignmentVersion,
                               boolean cashierOpened, boolean submitAuthorized) {
        @Override public String toString() { return "SubmissionAdmission[redacted]"; }
    }

    record SubmissionReview(Selection selection, SubmissionAdmission admission) {
        @Override public String toString() { return "SubmissionReview[redacted]"; }
    }

    private final DataSource source;
    private final String environment;
    private final JdbcTemplate jdbc;
    private final JdbcRemittanceShifts shifts;
    private final JdbcRemittanceRequests originals;
    private final CashierDenominations denominations;
    private final String policy;

    JdbcRemittancePostings(DataSource source, String environment, String policy) {
        this(source, environment, policy, JdbcRemittanceShifts.MISSING_OPENING);
    }

    JdbcRemittancePostings(DataSource source, String environment, String policy, JdbcRemittanceShifts.OpeningSource openings) {
        this.denominations = CashierDenominations.require(environment, policy);
        this.policy = policy;
        this.source = source;
        this.environment = environment;
        this.jdbc = new JdbcTemplate(source);
        this.jdbc.setQueryTimeout(5);
        this.shifts = new JdbcRemittanceShifts(source, environment, openings);
        this.originals = new JdbcRemittanceRequests(source, environment);
    }

    /** Caller selects IDs only. Finance derives every amount and version from the locked sources. */
    Selection previewVerified(RemittanceAccess access, RemittanceDeliveryEvidence orders, UUID courier,
                              UUID station, Reference shift, Reference assignment, List<UUID> collections) {
        return preview(access, originals(access, orders, courier, station), courier, station, shift, assignment, collections);
    }

    private CollectionProof originals(RemittanceAccess access, RemittanceDeliveryEvidence orders, UUID courier, UUID station) {
        return (resource, owner, collection) -> {
            if (!courier.equals(owner)) throw unavailable();
            return new JdbcOriginalCodReceipts(source, environment).remittance(resource, owner, collection,
                    () -> Action.COURIER_HISTORY.requireScope(resource, access, courier, station), orders);
        };
    }

    /** Called under SUBMIT admission in a fresh read, independently of the later write. */
    SubmissionReview reviewVerified(RemittanceAccess access, RemittanceDeliveryEvidence orders, UUID courier,
                                    UUID station, Reference shift, Reference assignment, List<UUID> collections) {
        return review(access, originals(access, orders, courier, station), courier, station, shift, assignment, collections);
    }

    SubmissionReview review(RemittanceAccess access, CollectionProof proof, UUID courier, UUID station,
                            Reference shift, Reference assignment, List<UUID> collections) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            Action.SUBMIT.requireScope(holder, access, courier, station);
            tx.requireCurrent();
            var fresh = preview(access, proof, courier, station, shift, assignment, collections);
            Action.SUBMIT.requireScope(tx.requireCurrent(), access, courier, station);
            tx.requireCurrent();
            return new SubmissionReview(fresh, new SubmissionAdmission(fresh.courierId(), fresh.stationId(),
                    fresh.shiftId(), fresh.shiftVersion(), fresh.shiftAssignmentId(), fresh.shiftAssignmentVersion(),
                    true, true));
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    Selection preview(RemittanceAccess access, CollectionProof proof, UUID courier, UUID station,
                      Reference shift, Reference assignment, List<UUID> collections) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            var current = shifts.forCourierReview(access, courier, station, shift, assignment);
            var ids = lockIds(tx, courier, List.copyOf(collections), true);
            var balances = balances(tx, proof, courier, ids, null);
            var selected = CourierRemittanceReview.select(current, courier, now(), balances);
            Action.COURIER_HISTORY.requireScope(tx.requireCurrent(), access, courier, station);
            tx.requireCurrent();
            // A write in this same transaction can bypass its own shared locks.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!Boolean.FALSE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (SELECT 1 FROM finance.cod_remittance_item
                                            WHERE collection_id=ANY(?::uuid[]))
                            """, Boolean.class, (Object) ids.toArray(UUID[]::new)))) throw unavailable();
                }
            });
            return selected;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // The scope and Station are rechecked under the shift lock before consuming any delivery facts.
    UUID submitVerified(RemittanceAccess access, RemittanceDeliveryEvidence orders, UUID courier, UUID key,
                        Selection reviewed, List<Declaration> declarations) {
        return submit(access, (resource, owner, collection) -> {
            if (!courier.equals(owner)) throw unavailable();
            return new JdbcOriginalCodReceipts(source, environment).remittance(resource, owner, collection,
                    () -> Action.SUBMIT.requireScope(resource, access, courier, reviewed.stationId()), orders);
        }, courier, key, reviewed, declarations);
    }

    UUID countVerified(RemittanceAccess access, CashierShiftAccess authority, RemittanceDeliveryEvidence orders,
                       UUID cashier, UUID station,
                       UUID request, UUID key, List<Observed> counts) {
        return count(access, authority, (resource, owner, collection) -> {
            if (cashier.equals(owner)) throw unavailable();
            return new JdbcOriginalCodReceipts(source, environment).remittance(resource, owner, collection,
                    () -> Action.COUNT.requireScope(resource, access, cashier, station), orders);
        }, cashier, station, request, key, counts, true);
    }

    /** First submission only. A pending cross-shift handover must use its own authorized evidence. */
    UUID submit(RemittanceAccess access, CollectionProof proof, UUID courier, UUID key,
                Selection reviewed, List<Declaration> declarations) {
        var tx = new CodTransaction(source, true);
        var holder = tx.requireCurrent();
        try {
            requireKey(key);
            if (reviewed == null || !reviewed.courierId().equals(courier)) throw unavailable();
            var submitted = List.copyOf(declarations);
            Action.COURIER_HISTORY.requireScope(holder, access, courier, reviewed.stationId());
            if (hasKey(tx, courier, key, false))
                return originals.recover(access, key, reviewed, submitted);
            var shift = shifts.forSubmission(access, courier, reviewed);
            if (hasKey(tx, courier, key, false))
                return originals.recover(access, key, reviewed, submitted);
            var balances = lockCollections(tx, proof, reviewed, null);
            var lines = CourierRemittanceReview.recheck(reviewed, shift, courier, now(), balances, submitted);
            var request = UUID.randomUUID();
            JdbcRemittanceRequests.stage(holder, shift.shift().id(), request, null);
            Action.SUBMIT.requireScope(tx.requireCurrent(), access, courier, shift.stationId());
            tx.requireCurrent();
            one(jdbc.update("""
                    INSERT INTO finance.cod_remittance_request
                        (id,shift_id,shift_version,environment,courier_id,original_key,audit_id,item_count)
                    VALUES (?,?,?,?,?,?,?,?)
                    """, request, shift.shift().id(), shift.shift().version(), environment,
                    courier, key, UUID.randomUUID(), lines.size()));
            for (var line : lines) {
                var due = line.original();
                one(jdbc.update("""
                        INSERT INTO finance.cod_remittance_item
                            (request_id,collection_id,delivery_assignment_version,due_vnd,declared_vnd)
                        VALUES (?,?,?,?,?)
                        """, request, due.collectionId(), due.assignmentVersion(), due.dueVnd(), line.declaredVnd()));
            }
            if (!request.equals(originals.verifySubmission(access, key, reviewed, submitted, request))) throw unavailable();
            return request;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    /** Internal request snapshot for the assigned Cashier. Never a count or a grant. */
    record PendingCount(UUID requestId, UUID cashierId, Selection selection,
                        List<Declaration> declarations, String policyVersion) {
        PendingCount { declarations = List.copyOf(declarations); }
        @Override public String toString() { return "PendingCount[redacted]"; }
    }

    PendingCount pendingCount(RemittanceAccess access, UUID cashier, UUID station, UUID request) {
        return pendingCount(access, cashier, station, request, null);
    }

    PendingCount pendingCount(RemittanceAccess access, UUID cashier, UUID station, UUID request, CashierShiftAccess staff) {
        var tx = new CodTransaction(source, false);
        var holder = tx.requireCurrent();
        try {
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, station);
            tx.requireCurrent();
            var lines = requestLines(tx, cashier, station, request);
            var scope = lines.getFirst().scope();
            shifts.forPreview(access, cashier, scope, staff);
            // Re-read after waiting for the shift. Original amounts come only from Finance.
            if (!lines.equals(requestLines(tx, cashier, station, request))) throw unavailable();
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, station);
            tx.requireCurrent();
            return originalForm(cashier, request, lines);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    // Immutable original request only, including after close. Never establishes current shift eligibility.
    PendingCount originalCount(RemittanceAccess access, UUID cashier, UUID station, UUID request) {
        var tx = new CodTransaction(source, false);
        Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, station);
        var lines = requestLines(tx, cashier, station, request);
        if (cashier.equals(lines.getFirst().scope().courierId())) throw unavailable();
        return originalForm(cashier, request, lines);
    }

    private PendingCount originalForm(UUID cashier, UUID request, List<Item> lines) {
        var declared = lines.stream().map(line -> new Declaration(line.due().collectionId(), line.declared())).toList();
        return new PendingCount(request, cashier, selection(lines.getFirst().scope(), lines), declared, policy);
    }

    private static Selection selection(Scope scope, List<Item> lines) {
        return new Selection(scope.courierId(), scope.stationId(), scope.shift().id(), scope.shift().version(),
                scope.assignment().id(), scope.assignment().version(), lines.stream().map(Item::due).toList());
    }

    UUID count(RemittanceAccess access, CashierShiftAccess authority, CollectionProof proof, UUID cashier, UUID station,
               UUID request, UUID key, List<Observed> counts) {
        return count(access, authority, proof, cashier, station, request, key, counts, false);
    }

    private UUID count(RemittanceAccess access, CashierShiftAccess authority, CollectionProof proof,
                       UUID cashier, UUID station, UUID request, UUID key, List<Observed> counts,
                       boolean requireOpenDesk) {
        var tx = new CodTransaction(source, true);
        var holder = tx.requireCurrent();
        try {
            requireKey(key);
            var observed = List.copyOf(counts);
            // Existing receipts use history admission only. Never accept a new count without both proofs.
            if (authority != null)
                authority.requireCurrent(holder, CashierShiftAccess.Action.COUNT, cashier, station, cashier);
            tx.requireCurrent();
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, station);
            tx.requireCurrent();
            var lines = requestLines(tx, cashier, station, request);
            var scope = lines.getFirst().scope();
            var selection = selection(scope, lines);
            // A confirmation must verify the original assigning actors even on replay.
            // The separate receipt lookup uses history authority and survives shift closure.
            if (!requireOpenDesk && hasKey(tx, cashier, key, true))
                return originals.recoverCount(access, cashier, key, request, selection, policy, observed);
            var shift = shifts.forCount(access, authority, cashier, scope, key);
            if (hasKey(tx, cashier, key, true))
                return originals.recoverCount(access, cashier, key, request, selection, policy, observed);
            var balances = lockCollections(tx, proof, selection, request);
            var expected = new ArrayList<Outstanding>();
            for (int i = 0; i < lines.size(); ++i) {
                var balance = balances.get(i);
                expected.add(new Outstanding(scope, balance.collection(), balance.creditedVnd(), lines.get(i).declared()));
            }
            var review = CashierCountReview.compare(shift, now(), scope, cashier, expected, observed, denominations);
            var receipt = UUID.randomUUID();
            JdbcRemittanceRequests.stage(holder, shift.shift().id(), request, receipt);
            Action.COUNT.requireScope(tx.requireCurrent(), access, cashier, station);
            tx.requireCurrent();
            one(jdbc.update("""
                    INSERT INTO finance.cod_count_receipt
                        (id,request_id,environment,cashier_id,original_key,audit_id,policy_version)
                    VALUES (?,?,?,?,?,?,?)
                    """, receipt, request, environment, cashier, key, UUID.randomUUID(), policy));
            for (var line : review.lines()) {
                var comparison = line.comparison();
                var measured = new Observed(line.collectionId(), comparison.countedVnd(), line.notes());
                var difference = comparison.discrepancy() || line.declarationMismatch();
                one(jdbc.update("""
                        INSERT INTO finance.cod_count_item
                            (request_id,collection_id,quantities,counted_vnd,accepted_vnd,outstanding_vnd,discrepancy_id)
                        VALUES (?,?,?,?,?,?,?)
                        """, request, line.collectionId(), denominations.quantities(measured).toArray(Long[]::new),
                        comparison.countedVnd(), line.allocatableVnd(), comparison.outstandingVnd(),
                        difference ? UUID.randomUUID() : null));
            }
            if (!receipt.equals(originals.verifyCount(access, cashier, key, request, selection, policy, observed, receipt)))
                throw unavailable();
            return receipt;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Item(Scope scope, int size, Due due, long declared) {
        @Override public String toString() { return "RemittanceRequestLine[redacted]"; }
    }

    private List<Item> requestLines(CodTransaction tx, UUID cashier, UUID station, UUID request) {
        JdbcRemittanceRequests.committed(tx.requireCurrent(), request, true);
        var items = jdbc.query("""
                SELECT r.courier_id,r.shift_id,r.shift_version,s.assignment_id,s.assignment_version,r.item_count,
                       i.collection_id,i.delivery_assignment_version,i.due_vnd,i.declared_vnd
                FROM finance.cod_remittance_request r
                JOIN finance.cod_cashier_shift_revision s
                  ON (s.shift_id,s.revision,s.environment)=(r.shift_id,r.shift_version,r.environment)
                JOIN finance.cod_remittance_item i ON i.request_id=r.id
                WHERE r.id=? AND r.environment=? AND s.cashier_id=? AND s.station_id=?
                """, (rs, n) -> new Item(new Scope(new Reference(request, 1),
                        new Reference(rs.getObject(2, UUID.class), rs.getLong(3)),
                        new Reference(rs.getObject(4, UUID.class), rs.getLong(5)),
                        station, rs.getObject(1, UUID.class)), rs.getInt(6),
                        new Due(rs.getObject(7, UUID.class), rs.getLong(8), rs.getLong(9)), rs.getLong(10)),
                request, environment, cashier, station);
        if (items.isEmpty() || items.size() != items.getFirst().size()) throw unavailable();
        items.sort(Comparator.comparing(i -> i.due().collectionId()));
        return items;
    }

    private List<Balance> lockCollections(CodTransaction tx, CollectionProof proof, Selection selection, UUID request) {
        var ids = lockIds(tx, selection.courierId(), selection.items().stream().map(Due::collectionId).toList(), false);
        var balances = balances(tx, proof, selection.courierId(), ids, request);
        for (int i = 0; i < ids.size(); i++) {
            var due = selection.items().get(i);
            var original = balances.get(i).collection();
            if (!due.collectionId().equals(original.collectionId())
                    || due.assignmentVersion() != original.original().delivery().assignment().version()
                    || due.dueVnd() != original.original().terms().expected().minorUnits()) throw unavailable();
        }
        return balances;
    }

    /** Only confirmed V91 receipts in this environment can supply a lock key. */
    private List<UUID> lockIds(CodTransaction tx, UUID courier, List<UUID> selected, boolean shared) {
        tx.requireCurrent();
        var ids = selected.stream().distinct().sorted().toList();
        if (ids.isEmpty() || ids.size() != selected.size()) throw unavailable();
        var actual = jdbc.query("""
                SELECT id FROM finance.cod_collection
                WHERE environment=? AND courier_id=? AND cash_confirmed AND method='SIMULATED_CASH'
                  AND id=ANY(?::uuid[])
                """, (rs, n) -> rs.getObject(1, UUID.class), environment, courier, ids.toArray(UUID[]::new));
        actual.sort(Comparator.naturalOrder());
        if (!ids.equals(actual)) throw unavailable();
        for (var id : actual) {
            JdbcOriginalCodReceipts.requireCommitted(tx.requireCurrent(), id);
            jdbc.query(shared
                    ? "SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))"
                    : "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                    (r, n) -> 0, "finance.remittance/v1/collection/" + id);
        }

        tx.requireCurrent();
        return ids;
    }

    private List<Balance> balances(CodTransaction tx, CollectionProof proof, UUID courier, List<UUID> ids, UUID request) {
        var result = new ArrayList<Balance>();
        for (var id : ids) {
            var original = proof.requireOriginal(tx.requireCurrent(), courier, id);
            tx.requireCurrent();
            if (original == null || !id.equals(original.collectionId())) throw unavailable();
            var confirmation = original.original();
            if (!courier.equals(confirmation.delivery().courierId())
                    || !CodBeneficiaries.supported(confirmation.terms().policyVersion(), environment)) throw unavailable();
            // The first claim requires an unused collection. A counted request must own its exact line.
            // A transferred pending amount has no prior count. No implicit new claim for a shortage.
            var matched = jdbc.queryForObject("""
                    SELECT EXISTS (
                      SELECT 1 FROM finance.cod_collection c
                       WHERE c.id=? AND c.environment=? AND c.courier_id=? AND c.original_key=?
                         AND c.obligation_id=? AND c.attempt_id=? AND c.cash_confirmed
                         AND c.method='SIMULATED_CASH' AND c.received_vnd=? AND c.collected_at=?
                         AND c.collected_at<=clock_timestamp()
                         AND NOT EXISTS (SELECT 1 FROM finance.cod_remittance_item i
                                          JOIN finance.cod_count_item k USING (request_id,collection_id)
                                         WHERE i.collection_id=c.id)
                         AND CASE WHEN ?::uuid IS NULL
                              THEN NOT EXISTS (SELECT 1 FROM finance.cod_remittance_item i WHERE i.collection_id=c.id)
                              ELSE EXISTS (SELECT 1 FROM finance.cod_remittance_item i WHERE i.collection_id=c.id
                                           AND i.request_id=? AND i.delivery_assignment_version=? AND i.due_vnd=?)
                             END)
                    """, Boolean.class, original.collectionId(), environment, courier, confirmation.key(),
                    confirmation.terms().obligation().id(), confirmation.evidence().attempt().id(),
                    confirmation.terms().expected().minorUnits(), java.sql.Timestamp.from(original.collectedAt()),
                    request, request, confirmation.delivery().assignment().version(), confirmation.terms().expected().minorUnits());
            if (!Boolean.TRUE.equals(matched)) throw unavailable();
            result.add(new Balance(original, 0));
        }
        return List.copyOf(result);
    }

    private boolean hasKey(CodTransaction tx, UUID actor, UUID key, boolean count) {
        tx.requireCurrent();
        String query = count
                ? "SELECT EXISTS (SELECT 1 FROM finance.cod_count_receipt WHERE environment=? AND cashier_id=? AND original_key=?)"
                : "SELECT EXISTS (SELECT 1 FROM finance.cod_remittance_request WHERE environment=? AND courier_id=? AND original_key=?)";
        return Boolean.TRUE.equals(jdbc.queryForObject(query, Boolean.class, environment, actor, key));
    }

    private Instant now() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs, n) -> rs.getTimestamp(1).toInstant());
    }

    private static void requireKey(UUID key) {
        if (key == null || key.equals(new UUID(0, 0))) throw unavailable();
    }

    private static void one(int rows) {
        if (rows != 1) throw unavailable();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_REMITTANCE_SOURCE_UNAVAILABLE");
    }
}
