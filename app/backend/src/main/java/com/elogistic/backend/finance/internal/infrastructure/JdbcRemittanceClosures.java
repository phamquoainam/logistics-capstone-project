package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CourierCodCollections.Recorded;
import com.elogistic.backend.finance.api.CourierCodCollections.Reference;
import com.elogistic.backend.finance.internal.infrastructure.JdbcRemittancePostings.CollectionProof;
import com.elogistic.backend.finance.api.CashierClosings;
import com.elogistic.backend.finance.api.RemittanceHolders;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.HolderStatement;
import com.elogistic.backend.finance.api.RemittanceAccess;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Desk;
import com.elogistic.backend.finance.api.CashierRemittanceReads.Totals;
import com.elogistic.backend.finance.api.RemittanceDeliveryEvidence;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Outstanding;
import com.elogistic.backend.finance.internal.domain.CashierCountReview.Scope;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Item;
import com.elogistic.backend.finance.api.RemittanceAccess.Action;
import com.elogistic.backend.finance.internal.domain.CashierShift;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Counted;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Holder;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Line;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Pending;
import com.elogistic.backend.finance.internal.domain.CashierShiftSummary.Summary;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Uses a reviewed server-side summary, never a page of results or client-authored totals. */
final class JdbcRemittanceClosures {
    /** Issue from the holder evidence owner, including explicit uncertainty. Retain checks through commit. */
    @FunctionalInterface
    interface Possession {
        void requireCurrent(Object resource, CashierShift shift, Line line, UUID proof);
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final JdbcRemittanceShifts shifts;
    private final String environment;
    private final RemittanceHolders.Issuer issuer;

    JdbcRemittanceClosures(DataSource source, String environment) {
        this(source, environment, JdbcRemittanceShifts.MISSING_OPENING);
    }

    JdbcRemittanceClosures(DataSource source, String environment, JdbcRemittanceShifts.OpeningSource openings) {
        this(source, environment, openings, null);
    }

    JdbcRemittanceClosures(DataSource source, String environment, JdbcRemittanceShifts.OpeningSource openings,
                           RemittanceHolders.Issuer issuer) {
        if (issuer != null && !"TEST".equals(environment)) throw unavailable();
        this.issuer = issuer;
        this.shifts = new JdbcRemittanceShifts(source, environment, openings);
        this.source = source;
        this.environment = environment;
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    private record Entry(UUID request, UUID courier, UUID collection, long due, long declared, UUID receipt,
                         UUID countedBy, Long counted, Long accepted, UUID discrepancy, Holder holder, UUID proof) {
        @Override public String toString() { return "CashDeskEntry[redacted]"; }
    }

    private List<Entry> reviewed(Summary summary, Map<UUID, UUID> pendingProofs) {
        var proofs = new java.util.HashMap<>(Map.copyOf(pendingProofs));
        var results = summary.lines().stream().map(line -> {
            var item = line.item();
            var scope = item.scope();
            // V96 requests and count receipts have exactly one immutable revision.
            if (scope.request().version() != 1) throw unavailable();
            if (item.evidence() instanceof Counted count) {
                if (count.receipt().version() != 1 || count.discrepancy().filter(d -> d.version() != 1).isPresent())
                    throw unavailable();
                var receipt = count.receipt().id();
                return new Entry(scope.request().id(), scope.courierId(), item.collectionId(),
                        line.dueVnd(), line.declaredVnd(), receipt, count.cashierId(), count.countedVnd(),
                        count.acceptedVnd(), count.discrepancy().map(Reference::id).orElse(null), Holder.CASHIER, receipt);
            }
            var owner = ((Pending) item.evidence()).holder();
            var proof = proofs.remove(item.collectionId());
            if ((owner == Holder.UNKNOWN) != (proof == null)) throw unavailable();
            return new Entry(scope.request().id(), scope.courierId(), item.collectionId(),
                    line.dueVnd(), line.declaredVnd(), null, null, null, null, null, owner, proof);
        }).toList();
        if (!proofs.isEmpty()) throw unavailable();
        return results;
    }

    private record Posted(Entry entry, long deliveryVersion) {}
    private record Checked(Summary summary, List<Entry> entries) {}
    private record Attestation(String side, UUID id, HolderStatement statement) {
        @Override public String toString() { return "Attestation[redacted]"; }
    }

    /** The caller already owns the shift lock. Both observations must have committed independently. */
    private Item observed(CodTransaction tx, RemittanceAccess access, CashierShift shift, Outstanding row,
                          Map<UUID, UUID> proofs) {
        var scope = row.scope();
        var id = row.receipt().collectionId();
        var pair = issuer.bind(Action.CLOSE, shift.cashierId(), shift.stationId(), access);
        if (pair == null) throw unavailable();
        pair.requireDistinct(tx.requireCurrent(), shift.stationId(), scope.courierId(), shift.cashierId());
        tx.requireCurrent();
        var statements = jdbc.query("""
                SELECT side,id,actor_id,holder,xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  FROM finance.cod_pending_holder_statement
                 WHERE environment=? AND request_id=? AND collection_id=?
                """, (rs,n) -> {
            if (!rs.getBoolean(5)) throw unavailable();
            return new Attestation(rs.getString(1),rs.getObject(2,UUID.class),
                    new HolderStatement(scope,id,rs.getObject(3,UUID.class),Holder.valueOf(rs.getString(4))));
        }, environment, scope.request().id(),id);
        if (statements.size() != 2) throw unavailable();
        var courier = statements.stream().filter(a -> a.side().equals("COURIER")).findFirst().orElseThrow();
        var cashier = statements.stream().filter(a -> a.side().equals("CASHIER")).findFirst().orElseThrow();
        var now = jdbc.queryForObject("SELECT clock_timestamp()", (rs,n) -> rs.getTimestamp(1).toInstant());
        var item = CashierShiftSummary.pendingItem(shift, now, row, courier.statement(), cashier.statement());
        if (((Pending)item.evidence()).holder() != Holder.UNKNOWN) proofs.put(id, cashier.id());
        return item;
    }

    // PostgreSQL reads its own writes. A lookup in the writer's transaction cannot establish
    // that this revision survived commit. Scope the marker to this physical transaction only.
    private record Closing(Object resource, Reference version) implements TransactionSynchronization {}

    static void requireCommitted(Object resource, Reference version) {
        for (var pending : TransactionSynchronizationManager.getSynchronizations()) {
            if (pending instanceof Closing closing && closing.resource() == resource
                    && closing.version().equals(version)) throw unavailable();
        }
    }

    record WaitingCash(UUID collectionId, Holder holder, long dueVnd) {
        @Override public String toString() { return "WaitingCash[redacted]"; }
    }

    record Preview(Desk desk, Totals totals, List<WaitingCash> pending) {
        Preview { pending = List.copyOf(pending); }
        @Override public String toString() { return "CashierClosePreview[redacted]"; }
    }

    /** Only project an authorized review. The server keeps the Summary and proof IDs for close.
     * Neither the journal page nor this projection is an input to the closing command. */
    static Preview preview(Summary summary) {
        var shift = summary.shift();
        var desk = new Desk(shift.stationId(), shift.shift(), shift.assignment(), shift.start(), shift.end());
        var pending = new ArrayList<WaitingCash>();
        long waiting = 0;
        int discrepancies = 0;
        for (var line : summary.lines()) {
            if (line.item().evidence() instanceof Pending held) {
                pending.add(new WaitingCash(line.item().collectionId(), held.holder(), line.dueVnd()));
                waiting = Math.addExact(waiting, line.dueVnd());
            } else if (line.needsReview()) {
                discrepancies++;
            }
        }
        var totals = new Totals(summary.lines().size(), pending.size(), discrepancies, summary.dueVnd(),
                summary.declaredVnd(), waiting, summary.confirmedCountedVnd(), summary.acceptedVnd(),
                Math.subtractExact(summary.outstandingVnd(), waiting), summary.unallocatedVnd());
        return new Preview(desk, totals, pending);
    }

    private Recorded requireOriginal(CodTransaction tx, CollectionProof originals, Posted row) {
        var e = row.entry();
        var original = originals.requireOriginal(tx.requireCurrent(), e.courier(), e.collection());
        tx.requireCurrent();
        if (original == null || !e.collection().equals(original.collectionId())
                || !e.courier().equals(original.original().delivery().courierId())
                || original.original().delivery().assignment().version() != row.deliveryVersion()
                || !CodBeneficiaries.supported(original.original().terms().policyVersion(), environment)
                || original.original().terms().expected().minorUnits() != e.due()) throw unavailable();
        return original;
    }

    CollectionProof collectionProof(RemittanceAccess access, RemittanceDeliveryEvidence orders,
                                            UUID cashier, UUID station) {
        if (orders == null) throw unavailable();
        var receipts = new JdbcOriginalCodReceipts(source, environment);
        return (resource, courier, collection) -> receipts.remittance(resource, courier, collection,
                () -> Action.CLOSE.requireScope(resource, access, cashier, station), orders);
    }

    /** Separate read transaction. No authority to close or to infer possession from a pending request. */
    Summary reviewVerified(RemittanceAccess access, RemittanceDeliveryEvidence orders, UUID cashier, Desk desk,
                           Possession evidence, Map<UUID, Pending> pending, Map<UUID, UUID> proofs) {
        return review(access, collectionProof(access, orders, cashier, desk.stationId()),
                cashier, desk, evidence, pending, proofs);
    }

    Summary review(RemittanceAccess access, CollectionProof originals,
                   UUID cashier, Desk desk, Possession evidence, Map<UUID, Pending> pending, Map<UUID, UUID> proofs) {
        return snapshot(access, originals, cashier, desk, evidence, pending, proofs).summary();
    }

    CashierClosings.Review reviewPosted(RemittanceAccess access, CollectionProof originals, UUID cashier, Desk desk) {
        var checked = snapshot(access, originals, cashier, desk, null, Map.of(), Map.of());
        return binding(checked.summary(), checked.entries());
    }

    private Checked snapshot(RemittanceAccess access, CollectionProof originals, UUID cashier, Desk desk,
                             Possession evidence, Map<UUID, Pending> pending, Map<UUID, UUID> proofs) {
        var tx = new CodTransaction(source, false);
        var resource = tx.requireCurrent();
        try {
            if (desk == null || originals == null) throw unavailable();
            Action.CLOSE.requireScope(resource, access, cashier, desk.stationId());
            var shift = shifts.forJournal(access, cashier, desk.stationId(), desk.shift(), desk.assignment());
            if (!shift.start().equals(desk.start()) || !shift.end().equals(desk.end())) throw unavailable();
            var rows = posted(shift, false);
            var checked = prepare(tx, access, originals, cashier, shift, rows, evidence, pending, proofs);
            Action.CLOSE.requireScope(tx.requireCurrent(), access, cashier, desk.stationId());
            tx.requireCurrent();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    tx.requireCurrent();
                    if (!rows.equals(posted(shift, false))) throw unavailable();
                }
            });
            return checked;
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        }
    }

    /** Load every request including those missing from a stale screen. No filter by client-provided line ids. */
    private List<Posted> posted(CashierShift shift, boolean closed) {
        var actual = jdbc.query("""
                SELECT r.id, r.courier_id, i.collection_id, i.due_vnd, i.declared_vnd,
                       c.id, c.cashier_id, k.counted_vnd, k.accepted_vnd, k.discrepancy_id,
                       x.holder, x.holder_proof_id, r.shift_version, x.count_receipt_id,
                       i.delivery_assignment_version, r.item_count, count(i.collection_id) OVER (PARTITION BY r.id),
                       c.environment
                  FROM finance.cod_remittance_request r
                  LEFT JOIN finance.cod_remittance_item i ON i.request_id=r.id
                  LEFT JOIN finance.cod_count_receipt c ON c.request_id=r.id
                  LEFT JOIN finance.cod_count_item k ON (k.request_id,k.collection_id)=(i.request_id,i.collection_id)
                  LEFT JOIN finance.cod_shift_close_item x ON (x.request_id,x.collection_id)=(i.request_id,i.collection_id)
                 WHERE r.environment=? AND r.shift_id=?
                """, (rs, n) -> {
            var receipt = rs.getObject(6, UUID.class);
            if (rs.getLong(13) != shift.shift().version() || rs.getInt(16) != rs.getLong(17)
                    || (receipt == null) != (rs.getObject(8) == null)
                    || (receipt != null && !environment.equals(rs.getString(18)))
                    || closed != (rs.getString(11) != null)
                    || (closed && !java.util.Objects.equals(receipt, rs.getObject(14, UUID.class)))) throw unavailable();
            var entry = new Entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                    rs.getLong(4), rs.getLong(5), receipt, rs.getObject(7, UUID.class),
                    rs.getObject(8, Long.class), rs.getObject(9, Long.class), rs.getObject(10, UUID.class),
                    closed ? Holder.valueOf(rs.getString(11)) : null, rs.getObject(12, UUID.class));
            return new Posted(entry, rs.getLong(15));
        }, environment, shift.shift().id());
        actual.sort(java.util.Comparator.comparing(row -> row.entry().collection()));
        return actual;
    }

    private void verify(CashierShift shift, List<Entry> expected, boolean closed) {
        verifyEntries(posted(shift, closed), expected, closed);
    }

    private void verifyEntries(List<Posted> rows, List<Entry> expected, boolean closed) {
        var actual = rows.stream().map(Posted::entry).toList();
        if (actual.size() != expected.size()) throw unavailable();
        for (int i = 0; i < actual.size(); ++i) {
            var e = expected.get(i);
            if (!closed) e = new Entry(e.request(), e.courier(), e.collection(), e.due(), e.declared(),
                    e.receipt(), e.countedBy(), e.counted(), e.accepted(), e.discrepancy(), null, null);
            if (!e.equals(actual.get(i))) throw unavailable();
        }
    }

    private boolean recorded(CashierShift shift, UUID key) {
        var found = jdbc.query("""
                SELECT shift_id,revision,station_id,cashier_id,assignment_id,assignment_version,closed,
                       starts_at,ends_at
                  FROM finance.cod_cashier_shift_revision
                 WHERE environment=? AND actor_id=? AND original_key=?
                """, (rs, n) -> rs.getBoolean(7)
                        && shift.shift().id().equals(rs.getObject(1, UUID.class))
                        && Math.incrementExact(shift.shift().version()) == rs.getLong(2)
                        && shift.stationId().equals(rs.getObject(3, UUID.class))
                        && shift.cashierId().equals(rs.getObject(4, UUID.class))
                        && shift.assignment().id().equals(rs.getObject(5, UUID.class))
                        && shift.assignment().version() == rs.getLong(6)
                        && shift.start().equals(rs.getTimestamp("starts_at").toInstant())
                        && shift.end().equals(rs.getTimestamp("ends_at").toInstant()),
                environment, shift.cashierId(), key);
        if (found.isEmpty()) return false;
        if (found.size() != 1 || !found.getFirst()) throw unavailable();
        return true;
    }

    Reference closeVerified(RemittanceAccess access, RemittanceDeliveryEvidence orders, Possession evidence,
                            UUID cashier, UUID key, Summary summary, Map<UUID, UUID> pendingProofs) {
        return close(access, collectionProof(access, orders, cashier, summary.shift().stationId()),
                evidence, cashier, key, summary, pendingProofs);
    }

    Reference close(RemittanceAccess access, CollectionProof originals, Possession evidence,
                    UUID cashier, UUID key, Summary summary, Map<UUID, UUID> pendingProofs) {
        return execute(access, originals, evidence, cashier, key, summary, pendingProofs, true);
    }

    Reference recover(RemittanceAccess access, UUID cashier, UUID key, Summary summary, Map<UUID, UUID> pendingProofs) {
        return execute(access, null, null, cashier, key, summary, pendingProofs, false);
    }

    private Reference execute(RemittanceAccess access, CollectionProof originals, Possession evidence,
                              UUID cashier, UUID key, Summary summary,
                              Map<UUID, UUID> pendingProofs, boolean allowClose) {
        var tx = new CodTransaction(source, allowClose);
        var holder = tx.requireCurrent();
        try {
            var shift = summary.shift();
            if (!shift.cashierId().equals(cashier) || key == null || key.equals(new UUID(0, 0))) throw unavailable();
            Action.CASHIER_HISTORY.requireScope(holder, access, cashier, shift.stationId());
            tx.requireCurrent();
            var proofs = Map.copyOf(pendingProofs);
            var entries = reviewed(summary, proofs);
            var version = new Reference(shift.shift().id(), Math.incrementExact(shift.shift().version()));
            // A retry through the command path must not acknowledge our own provisional close.
            requireCommitted(holder, version);
            // A concurrent copy can miss the receipt, wait on the shift and then see a
            // closed shift. Serialize original keys first, then read in a fresh statement.
            JdbcCashierShiftCommands.lockOriginalKey(jdbc, cashier, key);
            tx.requireCurrent();
            if (!recorded(shift, key)) {
                if (!allowClose || originals == null) throw unavailable();
                var current = shifts.forClose(access, cashier, shift.stationId(), shift.shift(), shift.assignment(), key);
                if (!shift.equals(current)) throw unavailable();
                // A previous review never carries Orders authority across transaction boundaries.
                // Bind the collection, amount and completed delivery again under the close lock.
                var rows = posted(current, false);
                verifyEntries(rows, entries, false);
                for (var row : rows) requireOriginal(tx, originals, row);
                for (var line : summary.lines()) {
                    if (line.item().evidence() instanceof Pending) {
                        if (evidence == null) throw unavailable();
                        evidence.requireCurrent(tx.requireCurrent(), shift, line, proofs.get(line.item().collectionId()));
                    }
                }
                postClose(tx, access, cashier, key, summary, version, entries);
            }
            verifyClosure(tx, access, cashier, key, shift, entries);
            return version;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Checked prepare(CodTransaction tx, RemittanceAccess access, CollectionProof originals, UUID cashier, CashierShift shift,
                            List<Posted> rows, Possession evidence, Map<UUID, Pending> pending, Map<UUID, UUID> proofs) {
        var waiting = new HashMap<>(Map.copyOf(pending));
        if (issuer != null && (evidence != null || !pending.isEmpty() || !proofs.isEmpty())) throw unavailable();
        var retained = new HashMap<>(Map.copyOf(proofs));
        var receipts = new ArrayList<Outstanding>();
        var journal = new ArrayList<Item>();
        for (var row : rows) {
            var e = row.entry();
            var scope = new Scope(new Reference(e.request(), 1), shift.shift(), shift.assignment(),
                    shift.stationId(), e.courier());
            if (cashier.equals(e.courier())) throw unavailable();
            var original = requireOriginal(tx, originals, row);
            // V96 permits only first claims or an uncounted carry-over. Partial credits
            // cannot be re-submitted. Use only the amount on the original collection.
            var outstanding = new Outstanding(scope, original, 0, e.declared());
            receipts.add(outstanding);
            if (e.receipt() == null && issuer != null) {
                journal.add(observed(tx, access, shift, outstanding, retained));
            } else if (e.receipt() == null) {
                var held = waiting.remove(e.collection());
                if (held == null || evidence == null) throw unavailable();
                journal.add(new Item(scope, e.collection(), held));
            } else {
                journal.add(new Item(scope, e.collection(), new Counted(new Reference(e.receipt(), 1),
                        e.countedBy(), e.counted(), e.accepted(),
                        Optional.ofNullable(e.discrepancy()).map(id -> new Reference(id, 1)))));
            }
        }
        if (!waiting.isEmpty()) throw unavailable();
        var summary = CashierShiftSummary.prepare(shift, receipts, journal);
        var entries = reviewed(summary, retained);
        verifyEntries(rows, entries, false);
        for (var line : summary.lines()) {
            if (issuer == null && line.item().evidence() instanceof Pending) {
                evidence.requireCurrent(tx.requireCurrent(), shift, line, retained.get(line.item().collectionId()));
            }
        }
        return new Checked(summary, entries);
    }

    private void postClose(CodTransaction tx, RemittanceAccess access, UUID cashier, UUID key,
                           Summary summary, Reference version, List<Entry> entries) {
        var shift = summary.shift();
        Action.CLOSE.requireScope(tx.requireCurrent(), access, cashier, shift.stationId());
        tx.requireCurrent();
        TransactionSynchronizationManager.registerSynchronization(new Closing(tx.requireCurrent(), version));
        persist(summary, version, entries, key);
    }

    private void verifyClosure(CodTransaction tx, RemittanceAccess access, UUID cashier, UUID key,
                               CashierShift shift, List<Entry> entries) {
        verify(shift, entries, true);
        Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, cashier, shift.stationId());
        tx.requireCurrent();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                tx.requireCurrent();
                if (!recorded(shift, key)) throw unavailable();
                verify(shift, entries, true);
            }
        });
    }

    // Every counted line names immutable V96 request, collection and receipt records.
    // Binding their ordered identities protects the review even if two totals are equal.
    private String fingerprint(Desk desk, UUID actor, List<Entry> entries) {
        var canonical = new StringBuilder("FIN03-CLOSE-1|").append(environment).append('|').append(actor)
                .append('|').append(desk.stationId()).append('|').append(desk.shift().id())
                .append('|').append(desk.shift().version()).append('|').append(desk.assignment().id())
                .append('|').append(desk.assignment().version()).append('|').append(desk.start()).append('|').append(desk.end());
        for (var e : entries) {
            if (e.receipt() == null) {
                if (issuer == null || e.holder() == null || (e.holder() == Holder.UNKNOWN) != (e.proof() == null))
                    throw unavailable();
                canonical.append("|PENDING|").append(e.request()).append('|').append(e.collection())
                        .append('|').append(e.due()).append('|').append(e.declared())
                        .append('|').append(e.holder()).append('|').append(e.proof());
                continue;
            }
            if (!actor.equals(e.countedBy()) || !e.receipt().equals(e.proof())
                    || e.holder() != Holder.CASHIER) throw unavailable();
            canonical.append('|').append(e.request()).append('|').append(e.collection()).append('|').append(e.receipt())
                    .append('|').append(e.due()).append('|').append(e.declared()).append('|').append(e.counted())
                    .append('|').append(e.accepted()).append('|').append(e.discrepancy());
        }
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(
                    canonical.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw unavailable();
        }
    }

    CashierClosings.Review reviewBinding(Summary summary) {
        return binding(summary, reviewed(summary, Map.of()));
    }

    private CashierClosings.Review binding(Summary summary, List<Entry> entries) {
        var view = preview(summary);
        var binding = fingerprint(view.desk(), summary.shift().cashierId(), entries);
        var pending = view.pending().stream().map(row -> new CashierClosings.Waiting(
                row.collectionId(), RemittanceHolders.Holder.valueOf(row.holder().name()), row.dueVnd())).toList();
        return new CashierClosings.Review(view.desk(), view.totals(), binding, pending);
    }

    Desk lookupReviewed(RemittanceAccess access, UUID actor, Desk desk, UUID key, String expected) {
        var tx = new CodTransaction(source, false);
        var resource = tx.requireCurrent();
        try {
            var closed = new JdbcCashierRemittanceReads(source, environment).recoverClosing(access, actor, desk, key);
            var original = new CashierShift(desk.shift(), desk.assignment(), desk.stationId(), actor,
                    desk.start(), desk.end(), CashierShift.State.OPEN);
            var entries = posted(original, true).stream().map(Posted::entry).toList();
            if (!fingerprint(desk, actor, entries).equals(expected)) throw unavailable();
            Action.CASHIER_HISTORY.requireScope(tx.requireCurrent(), access, actor, desk.stationId());
            tx.requireCurrent();
            return closed;
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        }
    }

    Desk confirmReviewed(RemittanceAccess access, CollectionProof originals, UUID actor, Desk desk,
                         UUID key, String expected) {
        var tx = new CodTransaction(source, true);
        var resource = tx.requireCurrent();
        try {
            Action.CLOSE.requireScope(resource, access, actor, desk.stationId());
            tx.requireCurrent();
            if (key == null || key.equals(new UUID(0, 0)) || expected == null) throw unavailable();
            JdbcCashierShiftCommands.lockOriginalKey(jdbc, actor, key);
            var prior = new CashierShift(desk.shift(), desk.assignment(), desk.stationId(), actor,
                    desk.start(), desk.end(), CashierShift.State.OPEN);
            if (recorded(prior, key)) return lookupReviewed(access, actor, desk, key, expected);

            // No read-lock upgrade. Rebuild from the complete journal under the exclusive close lock.
            var shift = shifts.forClose(access, actor, desk.stationId(), desk.shift(), desk.assignment(), key);
            if (!shift.equals(prior)) throw unavailable();
            var rows = posted(shift, false);
            var checked = prepare(tx, access, originals, actor, shift, rows, null, Map.of(), Map.of());
            var summary = checked.summary();
            var entries = checked.entries();
            if (!fingerprint(desk, actor, entries).equals(expected)) throw unavailable();
            var version = new Reference(shift.shift().id(), Math.incrementExact(shift.shift().version()));
            postClose(tx, access, actor, key, summary, version, entries);
            verifyClosure(tx, access, actor, key, shift, entries);
            return new Desk(shift.stationId(), version, shift.assignment(), shift.start(), shift.end());
        } catch (RuntimeException | Error failure) {
            resource.setRollbackOnly();
            throw failure;
        }
    }

    private void persist(Summary summary, Reference version, List<Entry> entries, UUID key) {
        var shift = summary.shift();
        int pending = Math.toIntExact(entries.stream().filter(e -> e.receipt() == null).count());
        int problems = Math.toIntExact(entries.stream().filter(e -> e.discrepancy() != null).count());
        if (jdbc.update("""
                INSERT INTO finance.cod_cashier_shift_revision
                  (shift_id,revision,environment,station_id,cashier_id,assignment_id,assignment_version,starts_at,
                   ends_at,closed,actor_id,original_key,audit_id,item_count,pending_count,discrepancy_count,
                   due_vnd,declared_vnd,counted_vnd,accepted_vnd)
                SELECT shift_id,?,environment,station_id,cashier_id,assignment_id,assignment_version,starts_at,
                       ends_at,true,cashier_id,?,?,?,?,?,?,?,?,?
                  FROM finance.cod_cashier_shift_revision WHERE shift_id=? AND revision=? AND NOT closed
                """, version.version(), key, UUID.randomUUID(), entries.size(), pending, problems, summary.dueVnd(),
                summary.declaredVnd(), summary.confirmedCountedVnd(), summary.acceptedVnd(),
                version.id(), shift.shift().version()) != 1) throw unavailable();
        for (var entry : entries) {
            if (jdbc.update("""
                    INSERT INTO finance.cod_shift_close_item
                      (shift_id,close_version,request_id,collection_id,holder,holder_proof_id,count_receipt_id)
                    VALUES (?,?,?,?,?,?,?)
                    """, version.id(), version.version(), entry.request(), entry.collection(), entry.holder().name(),
                    entry.proof(), entry.receipt()) != 1) throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("COD_CLOSURE_UNAVAILABLE");
    }
}
