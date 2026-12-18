package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Item;
import com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Receipt;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.Collection;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Restriction;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Review;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Bind V91 and Orders evidence to current TEST V97.1 decisions in the issuing transaction. */
final class JdbcReconciliationSources implements JdbcReconciliationJournal.Sources {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ReconciliationDeliveryEvidence deliveries;
    private final ReconciliationDeliveryEvidence.PendingReads pendingReads;

    JdbcReconciliationSources(DataSource source, ReconciliationDeliveryEvidence deliveries,
                              ReconciliationDeliveryEvidence.PendingReads pendingReads) {
        this.source = Objects.requireNonNull(source);
        this.jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.deliveries = Objects.requireNonNull(deliveries);
        this.pendingReads = Objects.requireNonNull(pendingReads);
    }

    @Override public List<Checks> verify(JdbcReconciliationJournal.Scope scope, CodReconciliationDay day,
                                         List<Obligation> obligations) {
        var pending = new HashMap<UUID,Optional<Collection>>();
        for (var row : scope.observations()) {
            if (pending.putIfAbsent(row.obligation(), row.line().map(l -> l.collection())) != null)
                throw new Unavailable();
        }
        if (pending.isEmpty() || !(scope.resource() instanceof ConnectionHolder holder)
                || TransactionSynchronizationManager.getResource(source) != holder) throw new Unavailable();
        var organization = scope.assignment().organizationId();
        var keys = Set.copyOf(pending.keySet());
        var decisions = reviews(jdbc, organization, keys, null);
        var result = new ArrayList<Checks>();
        for (var due : obligations) {
            var item = pending.remove(due.id());
            if (item == null || !scope.assignment().organizationId().equals(due.organization())) throw new Unavailable();
            var controls = new Controls(decisions.get(Optional.empty()), decisions.get(Optional.of(due.id())));
            if (item.isEmpty()) {
                result.add(pending(scope,due,controls));
            } else {
                result.add(collected(scope, due, item.orElseThrow(), controls));
            }
        }
        if (!pending.isEmpty()) throw new Unavailable();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (Thread.currentThread() != thread || TransactionSynchronizationManager.getResource(source) != holder
                        || holder.getConnection() != connection || !decisions.equals(reviews(jdbc, organization, keys, null)))
                    throw new Unavailable();
            }
        });
        return List.copyOf(result);
    }

    private record Decision(Review review, Instant recorded, boolean disputed, boolean held, boolean restricted) {}

    private record Controls(Decision organization, Decision obligation) {
        Restriction restriction() {
            if (organization.disputed || obligation.disputed) return Restriction.DISPUTE;
            if (organization.held || obligation.held) return Restriction.FINANCIAL_HOLD;
            if (organization.restricted || obligation.restricted) return Restriction.RESTRICTED;
            return Restriction.CLEAR;
        }
        EvidenceTime observed() {
            var at = organization.recorded.isAfter(obligation.recorded) ? organization.recorded : obligation.recorded;
            return new EvidenceTime(at,at);
        }
    }

    // Replay uses the period close time, not subsequent changes to the reviewer roster.
    static Set<UUID> reviewersAtClose(JdbcTemplate jdbc, UUID organization, Set<UUID> obligations, Instant closed) {
        var actors = new HashSet<UUID>();
        for (var row : reviews(jdbc,organization,obligations,Objects.requireNonNull(closed)).values())
            actors.add(row.review.actor());
        return Set.copyOf(actors);
    }

    // Rank first. An expired, uncommitted or incompatible latest row must never reveal an older clearance.
    private static Map<Optional<UUID>,Decision> reviews(JdbcTemplate jdbc, UUID organization,
                                                        Set<UUID> obligations, Instant closed) {
        if (obligations.isEmpty()) throw new Unavailable();
        var params = new MapSqlParameterSource()
                .addValue("org",organization).addValue("items",obligations)
                .addValue("closed",closed == null ? null : closed.atOffset(java.time.ZoneOffset.UTC),java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
        return new NamedParameterJdbcTemplate(jdbc).query("""
            SELECT * FROM (
                SELECT id, actor_id, obligation_id, revision, recorded_at, valid_until, disputed, held, restricted,
                       environment, policy_version, xmin AS source_xid,
                       dense_rank() OVER (PARTITION BY obligation_id ORDER BY revision DESC) AS position_no
                FROM finance.cod_control_revision
                WHERE organization_id=:org AND (obligation_id IS NULL OR obligation_id IN (:items))
                  AND (CAST(:closed AS timestamp with time zone) IS NULL OR recorded_at<=:closed)
            ) candidates
            WHERE position_no=1 AND environment='TEST' AND policy_version='DEC-19' AND revision>0
              AND recorded_at<=clock_timestamp()
              AND valid_until>COALESCE(CAST(:closed AS timestamp with time zone),clock_timestamp())
              AND source_xid IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
            """, params, rows -> {
                var decisions = new HashMap<Optional<UUID>,Decision>();
                while (rows.next()) {
                    var item = Optional.ofNullable(rows.getObject("obligation_id",UUID.class));
                    var review = new Review(rows.getObject("id",UUID.class),rows.getObject("actor_id",UUID.class));
                    var row = new Decision(review,rows.getTimestamp("recorded_at").toInstant(),
                            rows.getObject("disputed",Boolean.class),rows.getObject("held",Boolean.class),
                            rows.getObject("restricted",Boolean.class));
                    if (decisions.putIfAbsent(item,row) != null) throw new Unavailable();
                }
                if (!decisions.containsKey(Optional.empty()) || decisions.size() != obligations.size()+1)
                    throw new Unavailable();
                return Map.copyOf(decisions);
            });
    }

    private ReconciliationDeliveryEvidence.Pending uncollected(Obligation due) {
        var rows = jdbc.query("""
            SELECT o.quote_id,o.booking_operation_key FROM finance.cod_obligation o
            WHERE o.id=? AND o.shipment_id=? AND o.organization_id=? AND o.revision=1
              AND o.environment='TEST' AND o.currency='VND' AND o.policy_version='BUSINESS_COD_CASH_V1'
              AND o.amount_vnd=? AND NOT EXISTS (SELECT 1 FROM finance.cod_collection c WHERE c.obligation_id=o.id)
            """, (r,n) -> new ReconciliationDeliveryEvidence.Pending(due.organization(),due.shipment(),due.id(),
                    r.getObject(1,UUID.class),r.getObject(2,UUID.class)),
                due.id(),due.shipment(),due.organization(),due.expectedVnd());
        if (rows.size()!=1 || rows.getFirst().quote()==null || rows.getFirst().bookingKey()==null)
            throw new Unavailable();
        return rows.getFirst();
    }

    private Checks pending(JdbcReconciliationJournal.Scope scope, Obligation due, Controls control) {
        if (TransactionSynchronizationManager.getResource(source) != scope.resource()) throw new Unavailable();
        var binding = uncollected(due);
        var access = new Admission(scope);
        List<UUID> parcels;
        try {
            parcels = List.copyOf(pendingReads.requirePending(resource -> {
                access.check(resource);
                return binding;
            }));
        } finally {
            access.open = false;
        }
        var members = java.util.Set.copyOf(parcels);
        if (!access.verified || members.isEmpty() || members.size()!=parcels.size()
                || !binding.equals(uncollected(due))) throw new Unavailable();
        return new Checks(due,members,java.util.Map.of(),Optional.empty(),control.restriction(),control.observed(),
                control.organization.review,control.obligation.review);
    }

    private final class Admission {
        private final Thread thread = Thread.currentThread();
        private final JdbcReconciliationJournal.Scope scope;
        private boolean open = true;
        private boolean verified;

        Admission(JdbcReconciliationJournal.Scope scope) { this.scope = scope; }

        void check(Object resource) {
            if (thread != Thread.currentThread() || !open || resource != scope.resource()
                    || TransactionSynchronizationManager.getResource(source) != resource
                    || !scope.assignment().equals(scope.access().requireCurrent(resource,scope.assignment().organizationId())))
                throw new SecurityException();
            verified = true;
        }
    }

    private Checks collected(JdbcReconciliationJournal.Scope scope, Obligation due, Collection cash, Controls control) {
        if (!cash.organization().equals(due.organization()) || !cash.shipment().equals(due.shipment())
                || !cash.obligation().equals(due.id()) || cash.receivedVnd() != due.expectedVnd()
                || TransactionSynchronizationManager.getResource(source) != scope.resource()) throw new Unavailable();
        var receipt = load(cash);
        var access = new Admission(scope);
        List<ReconciliationDeliveryEvidence.Time> times;
        try {
            times = List.copyOf(deliveries.verify(resource -> {
                access.check(resource);
                return receipt;
            }));
        } finally {
            access.open = false;
        }
        if (!access.verified || !receipt.equals(load(cash))) throw new Unavailable();
        var expected = new HashSet<UUID>();
        for (var item : receipt.items()) if (!expected.add(item.parcel())) throw new Unavailable();
        var pods = new HashMap<UUID,EvidenceTime>();
        Instant occurred = null, recorded = null;
        for (var fact : times) {
            if (!expected.contains(fact.parcel()) || fact.deliveredAt().isAfter(receipt.collectedAt())
                    || fact.podAcceptedAt().isAfter(fact.deliveredAt())
                    || fact.deliveryRecordedAt().isBefore(fact.deliveredAt())
                    || fact.podRecordedAt().isBefore(fact.podAcceptedAt())
                    || pods.putIfAbsent(fact.parcel(),new EvidenceTime(fact.podAcceptedAt(),fact.podRecordedAt())) != null)
                throw new Unavailable();
            if (occurred == null || fact.deliveredAt().isAfter(occurred)) occurred = fact.deliveredAt();
            if (recorded == null || fact.deliveryRecordedAt().isAfter(recorded)) recorded = fact.deliveryRecordedAt();
        }
        if (!pods.keySet().equals(expected)) throw new Unavailable();
        return new Checks(due,expected,pods,Optional.of(new EvidenceTime(occurred,recorded)),
                control.restriction(),control.observed(),
                control.organization.review,control.obligation.review);
    }

    private Receipt load(Collection cash) {
        return jdbc.query("""
            SELECT c.attempt_id,i.parcel_id,i.delivery_attempt_id,i.pod_id
            FROM finance.cod_collection c
            JOIN finance.cod_collection_item i ON i.collection_id=c.id
            WHERE c.id=? AND c.obligation_id=? AND c.environment='TEST' AND c.courier_id=?
              AND c.received_vnd=? AND c.collected_at=? AND c.cash_confirmed AND c.method='SIMULATED_CASH'
            ORDER BY i.parcel_id
            """, rows -> {
                var items = new ArrayList<Item>();
                UUID group = null;
                while (rows.next()) {
                    var current = rows.getObject("attempt_id",UUID.class);
                    if (current == null || (group != null && !group.equals(current))) throw new Unavailable();
                    group = current;
                    items.add(new Item(rows.getObject("parcel_id",UUID.class),
                            rows.getObject("delivery_attempt_id",UUID.class), rows.getObject("pod_id",UUID.class)));
                }
                if (items.isEmpty()) throw new Unavailable();
                return new Receipt(cash.organization(),cash.shipment(),cash.obligation(),cash.collection(),
                        group,cash.courier(),cash.time().occurredAt(),items);
            },cash.collection(),cash.obligation(),cash.courier(),cash.receivedVnd(),
                java.sql.Timestamp.from(cash.time().occurredAt()));
    }
}
