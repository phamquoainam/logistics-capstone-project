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
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Resolution;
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
    private final Optional<JdbcCodReviewEvidence> evidence;
    private final ReconciliationDeliveryEvidence deliveries;
    private final ReconciliationDeliveryEvidence.PendingReads pendingReads;

    JdbcReconciliationSources(DataSource source, ReconciliationDeliveryEvidence deliveries,
                              ReconciliationDeliveryEvidence.PendingReads pendingReads) {
        this(source,deliveries,pendingReads,Optional.empty());
    }

    JdbcReconciliationSources(DataSource source, ReconciliationDeliveryEvidence deliveries,
                              ReconciliationDeliveryEvidence.PendingReads pendingReads,
                              Optional<JdbcCodReviewEvidence> evidence) {
        this.evidence=Objects.requireNonNull(evidence);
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
        var resolved = resolutions(scope,day);
        var result = new ArrayList<Checks>();
        for (var due : obligations) {
            var item = pending.remove(due.id());
            if (item == null || !scope.assignment().organizationId().equals(due.organization())) throw new Unavailable();
            var controls = new Controls(decisions.get(Optional.empty()), decisions.get(Optional.of(due.id())));
            evidence.ifPresent(store -> store.requireControl(holder,
                    new JdbcCodReviewEvidence.Scope(organization,due.shipment(),due.id()),
                    day.date(),controls.obligation().review().id()));
            if (item.isEmpty()) {
                result.add(pending(scope,due,controls));
            } else {
                result.add(collected(scope, due, item.orElseThrow(), controls,Optional.ofNullable(resolved.get(due.id()))));
            }
        }
        if (!pending.isEmpty()) throw new Unavailable();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (Thread.currentThread() != thread || TransactionSynchronizationManager.getResource(source) != holder
                        || holder.getConnection() != connection || !decisions.equals(reviews(jdbc, organization, keys, null))
                        || !resolved.equals(resolutions(scope,day)))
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

    /** Corrections require explicit current controls. An exclusion alone is not evidence of a hold. */
    static void requireCorrectionHold(JdbcTemplate jdbc, UUID organization, UUID obligation) {
        var items=Set.of(obligation);
        var current=reviews(jdbc,organization,items,null);
        var controls=new Controls(current.get(Optional.empty()),current.get(Optional.of(obligation)));
        if (controls.restriction()!=Restriction.FINANCIAL_HOLD) throw new Unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly || !current.equals(reviews(jdbc,organization,items,null))) throw new Unavailable();
            }
        });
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
              AND o.environment='TEST' AND o.currency='VND' AND o.policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1')
              AND o.amount_vnd=? AND NOT EXISTS (SELECT 1 FROM finance.cod_collection c WHERE c.obligation_id=o.id)
            """, (r,n) -> new ReconciliationDeliveryEvidence.Pending(due.organization(),due.shipment(),due.id(),
                    r.getObject(1,UUID.class),r.getObject(2,UUID.class),personalAccount(due.id())),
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

    /** Only owner-committed pairs predating cutoff can affect this period. Never mutate the old count. */
    private Map<UUID,Resolution> resolutions(JdbcReconciliationJournal.Scope scope, CodReconciliationDay day) {
        var items = new HashSet<UUID>();
        for (var row : scope.observations()) {
            if (row.line().flatMap(l -> l.count()).filter(c -> day.knownBeforeCutoff(c.time())
                    && c.discrepancy().isPresent()).isPresent()) items.add(row.obligation());
        }
        return resolutions(jdbc,scope.assignment().organizationId(),day,items);
    }

    static Map<UUID,Resolution> resolutions(JdbcTemplate jdbc, UUID organization, CodReconciliationDay day,
                                            Set<UUID> items) {
        if (items.isEmpty()) return Map.of();
        var params = new MapSqlParameterSource().addValue("org",organization)
                .addValue("items",items).addValue("cutoff",java.sql.Timestamp.from(day.cutoff()));
        return new NamedParameterJdbcTemplate(jdbc).query("""
            SELECT d.obligation_id,d.id,d.source_ref,d.actor_id,d.recorded_at,a.id first_id,z.id second_id,
                   a.actor_id first_actor,z.actor_id second_actor,z.collection_id,z.amount_vnd,z.action,
                   c.courier_id,h.cashier_id
              FROM finance.cod_discrepancy_revision d
              JOIN finance.cod_discrepancy_revision o ON o.case_id=d.case_id AND o.revision=1
              JOIN finance.cod_discrepancy_correction z ON z.id=d.correcting_receipt_id AND z.case_id=o.case_id
              JOIN finance.cod_discrepancy_correction a ON a.id=z.previous_id AND a.case_id=z.case_id
              JOIN finance.cod_collection c ON c.id=z.collection_id AND c.obligation_id=d.obligation_id
              JOIN finance.cod_cashier_shift_revision h ON h.shift_id=z.shift_id AND h.revision=z.shift_version
              JOIN finance.cod_count_item i ON i.request_id=z.request_id AND i.collection_id=c.id
              JOIN finance.cod_remittance_request r ON r.id=i.request_id AND r.courier_id=c.courier_id
              JOIN finance.cod_cashier_shift_revision s ON s.shift_id=r.shift_id AND s.revision=r.shift_version
                  AND s.station_id=h.station_id AND s.environment='TEST'
             WHERE d.obligation_id IN (:items) AND d.revision=2 AND d.decision='RESOLVED'
               AND d.recorded_at<:cutoff AND o.obligation_id=d.obligation_id AND o.source_ref=d.source_ref
               AND i.discrepancy_id=d.source_ref AND o.decision='OPEN' AND d.source_version=1 AND o.source_version=1
               AND a.source_revision=1 AND z.source_revision=1 AND a.organization_id=:org AND z.organization_id=:org
               AND a.request_id=z.request_id AND a.collection_id=z.collection_id AND a.amount_vnd=z.amount_vnd
               AND a.previous_id IS NULL AND a.actor_id<>z.actor_id AND a.shift_id=z.shift_id
               AND a.shift_version=z.shift_version AND a.station_id=z.station_id AND z.station_id=h.station_id
               AND h.environment='TEST' AND h.shift_action='OPEN' AND NOT h.closed
               AND o.recorded_at<=a.recorded_at AND a.recorded_at<=z.recorded_at AND z.recorded_at<=d.recorded_at
               AND ((a.action='SUBMIT_SHORTAGE' AND z.action='ACCEPT_SHORTAGE' AND z.amount_vnd=i.outstanding_vnd)
                 OR (a.action='ISSUE_EXCESS' AND z.action='ACK_EXCESS' AND z.amount_vnd=i.excess_vnd))
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND z.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND NOT EXISTS (SELECT 1 FROM finance.cod_discrepancy_revision other
                    WHERE other.obligation_id=d.obligation_id AND other.revision=1 AND other.case_id<>d.case_id)
            """,params,rs -> {
                var result = new HashMap<UUID,Resolution>();
                while (rs.next()) {
                    boolean shortage = rs.getString("action").equals("ACCEPT_SHORTAGE");
                    var desk = rs.getObject("cashier_id",UUID.class);
                    var courier = rs.getObject("courier_id",UUID.class);
                    if (!desk.equals(rs.getObject(shortage ? "second_actor" : "first_actor",UUID.class))
                            || !courier.equals(rs.getObject(shortage ? "first_actor" : "second_actor",UUID.class)))
                        throw new Unavailable();
                    var at = rs.getTimestamp("recorded_at").toInstant();
                    var resolution = new Resolution(rs.getObject("id",UUID.class),rs.getObject("source_ref",UUID.class),
                            rs.getObject("collection_id",UUID.class),rs.getObject("first_id",UUID.class),
                            rs.getObject("second_id",UUID.class),desk,rs.getObject("actor_id",UUID.class),
                            rs.getLong("amount_vnd"),new EvidenceTime(at,at));
                    if (result.putIfAbsent(rs.getObject("obligation_id",UUID.class),resolution)!=null)
                        throw new Unavailable();
                }
                return Map.copyOf(result);
            });
    }

    private Checks collected(JdbcReconciliationJournal.Scope scope, Obligation due, Collection cash, Controls control,
                             Optional<Resolution> resolution) {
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
                control.organization.review,control.obligation.review,resolution);
    }

    private UUID personalAccount(UUID obligation) {
        var policy=jdbc.queryForObject("SELECT policy_version FROM finance.cod_obligation WHERE id=?",String.class,obligation);
        if ("BUSINESS_COD_CASH_V1".equals(policy)) return null;
        if (!"PERSONAL_COD_CASH_V1".equals(policy)) throw new Unavailable();
        return jdbc.queryForObject("""
            SELECT b.account_id FROM finance.cod_beneficiary b JOIN finance.cod_obligation o ON o.organization_id=b.id
             WHERE o.id=? AND b.kind='PERSONAL' AND b.account_id IS NOT NULL AND b.organization_id IS NULL
            """,UUID.class,obligation);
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
                        group,cash.courier(),cash.time().occurredAt(),items,personalAccount(cash.obligation()));
            },cash.collection(),cash.obligation(),cash.courier(),cash.receivedVnd(),
                java.sql.Timestamp.from(cash.time().occurredAt()));
    }
}
