package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodReconciliationAccess;
import com.elogistic.backend.finance.api.CodReconciliationPreview;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceComparison.*;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.*;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot;
import com.elogistic.backend.finance.internal.domain.ReconciliationSnapshot.Checks;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** R24 cash totals and pre-close evidence checks. Never inserts receipts or authorizes payment. */
final class JdbcReconciliationJournal {
    private final ReconciliationReadTransaction reads;
    private final JdbcTemplate jdbc;
    private final ReconciliationCutoffs cutoffs;

    private final com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Cancellations cancellations;

    JdbcReconciliationJournal(DataSource source, String environment) {
        this(source,environment,null);
    }

    JdbcReconciliationJournal(DataSource source, String environment,
            com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Cancellations cancellations) {
        this(source,environment,cancellations,null);
    }

    JdbcReconciliationJournal(DataSource source,String environment,
            com.elogistic.backend.finance.api.ReconciliationDeliveryEvidence.Cancellations cancellations,
            ReconciliationCutoffs cutoffs) {
        this.cutoffs=cutoffs;
        this.cancellations=cancellations;
        reads = new ReconciliationReadTransaction(source,environment);
        jdbc = new JdbcTemplate(source);
    }

    // One statement snapshot. A successor only supersedes the prior claim from its own posting date.
    // V96 enforces a single successor backed by a closed shift, Courier custody and no prior count.
    private static final String SQL = """
        SELECT o.id due_id,o.shipment_id,o.organization_id,o.created_at,o.amount_vnd,o.currency,o.policy_version,
               c.id cash_id,c.environment cash_env,c.courier_id,c.received_vnd,c.collected_at,c.cash_confirmed,c.method,
               i.request_id,i.due_vnd,i.declared_vnd,r.environment req_env,r.courier_id submitter,r.recorded_at submitted,
               t.id receipt_id,t.environment tally_env,t.cashier_id,t.recorded_at counted,
               k.collection_id counted_cash,k.counted_vnd,k.accepted_vnd,k.outstanding_vnd,k.excess_vnd,k.discrepancy_id
          FROM finance.cod_obligation o
          LEFT JOIN finance.cod_collection c ON c.obligation_id=o.id
          LEFT JOIN finance.cod_remittance_item i ON i.collection_id=c.id
          LEFT JOIN finance.cod_remittance_request r ON r.id=i.request_id
          LEFT JOIN finance.cod_count_receipt t ON t.request_id=r.id
          LEFT JOIN finance.cod_count_item k ON k.request_id=r.id AND k.collection_id=c.id
         WHERE o.environment='TEST' AND o.organization_id=? AND o.created_at<?
           AND NOT EXISTS (SELECT 1 FROM finance.cod_reconciliation_period p
                            WHERE p.organization_id=o.organization_id AND p.business_date>=? AND p.id IS DISTINCT FROM ?)
           AND NOT EXISTS (SELECT 1 FROM finance.cod_reconciliation_line l
                            WHERE l.obligation_id=o.id AND l.outcome='MATCHED' AND l.period_id IS DISTINCT FROM ?)
           AND (i.previous_request_id IS NULL OR r.recorded_at<?)
           AND NOT EXISTS (SELECT 1 FROM finance.cod_remittance_item next_item
                              JOIN finance.cod_remittance_request next_request ON next_request.id=next_item.request_id
                             WHERE next_item.collection_id=c.id AND next_item.previous_request_id=i.request_id
                               AND next_request.recorded_at<?)
         ORDER BY o.id
        """;

    Totals read(CodReconciliationAccess access, UUID organization, CodReconciliationDay day) {
        if (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw new Unavailable();
        return reads.authorized(access, organization, assignment -> {
            var input = load(assignment.organizationId(), day);
            return CodRemittanceReport.summarize(day, organization, input.obligations(), input.observations());
        });
    }

    record Scope(Object resource, CodReconciliationAccess access, CodReconciliationAccess.Assignment assignment,
                 List<Observation> observations) {
        @Override public String toString() { return "ReconciliationScope[redacted]"; }
    }

    /** Owner callback on the same resource. Missing authoritative observations must abort.
     * Owning producers retain their own locks and currentness checks through transaction completion. */
    interface Sources {
        List<Checks> verify(Scope scope, CodReconciliationDay day, List<Obligation> obligations);
    }

    CodReconciliationDay window(CodReconciliationAccess.Assignment assignment,CodReconciliationDay daily,
                                com.elogistic.backend.finance.api.CodReconciliationReceipts.Original close) {
        return cutoffs==null ? daily : cutoffs.window(jdbc,assignment,daily,close);
    }

    /** Bind owning readers once at composition. READ may share Identity's writable connection, but issues no writes. */
    CodReconciliationPreview previews(java.time.ZoneId businessZone, Sources sources) {
        java.util.Objects.requireNonNull(businessZone);
        java.util.Objects.requireNonNull(sources);
        return (access, organization, date) -> reads.preview(access, organization, (resource, assignment) -> {
            var day = window(assignment,new CodReconciliationDay(date,businessZone),null);
            var input = load(organization, day);
            var verified = sources.verify(new Scope(resource,access,assignment,input.observations()), day, input.obligations());
            var summary = ReconciliationSnapshot.preview(resource, access, assignment, day,
                    input.obligations(), input.observations(), input.cashiers(), verified);
            if (!input.equals(load(organization, day))) throw new Unavailable();
            if (cutoffs!=null) cutoffs.remember(assignment,summary);
            return summary;
        });
    }

    /** Read and recheck before a close. This snapshot alone does not authorize a write. */
    ReconciliationSnapshot.Snapshot reviewForClose(CodReconciliationAccess access, UUID organization,
                                                   CodReconciliationDay day, Sources sources) {
        return reviewForClose(access,organization,day,sources,null,null);
    }

    ReconciliationSnapshot.Snapshot reviewForClose(CodReconciliationAccess access, UUID organization,
            CodReconciliationDay day, Sources sources, UUID closingPeriod,
            java.util.function.BiConsumer<List<UUID>,List<UUID>> locks) {
        return reads.forClose(access, organization, (resource, assignment) -> {
            if (closingPeriod != null) {
                var probe = load(organization,day);
                var order = java.util.Comparator.comparing(UUID::toString);
                locks.accept(probe.obligations().stream().map(Obligation::id).sorted(order).toList(),
                        probe.observations().stream().flatMap(r -> r.line().stream())
                            .map(l -> l.collection().collection()).distinct().sorted(order).toList());
                if (!probe.equals(load(organization,day))) throw new Unavailable();
                if (!assignment.equals(access.requireCurrent(resource,organization))) throw new SecurityException();
                return inspectLocked(access,organization,day,sources,closingPeriod,resource,assignment,probe);
            }
            return inspectLocked(access,organization,day,sources,null,resource,assignment,load(organization,day));
        });
    }

    private ReconciliationSnapshot.Snapshot inspectLocked(CodReconciliationAccess access, UUID organization,
            CodReconciliationDay day, Sources sources, UUID closingPeriod,
            org.springframework.jdbc.datasource.ConnectionHolder resource,
            CodReconciliationAccess.Assignment assignment, CashInput input) {
        var verified = sources.verify(new Scope(resource,access,assignment,input.observations()), day, input.obligations());
        var snapshot = ReconciliationSnapshot.closeView(resource, access, assignment, day,
                input.obligations(), input.observations(), input.cashiers(), verified);
        if (!input.equals(load(organization, day))) throw new Unavailable();
        if (closingPeriod != null) {
            var thread = Thread.currentThread();
            var connection = resource.getConnection();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    // Ignore only this transaction's own period. Never retain the issuer's public Access.
                    if (readOnly || Thread.currentThread()!=thread || !reads.bound(resource,connection)
                            || !input.equals(load(organization,day,closingPeriod))) throw new Unavailable();
                }
            });
        }
        return snapshot;
    }

    private record CashInput(List<Obligation> obligations, List<Observation> observations, Map<UUID, UUID> cashiers) {
        @Override public String toString() { return "ReconciliationCashInput[redacted]"; }
    }

    private CashInput load(UUID organization, CodReconciliationDay day) {
        return load(organization,day,null);
    }

    private CashInput load(UUID organization, CodReconciliationDay day, UUID ownPeriod) {
        var cutoff = Timestamp.from(day.cutoff());
        return jdbc.query(SQL, rs -> {
            var obligations = new ArrayList<Obligation>();
            var observations = new ArrayList<Observation>();
            var cashiers = new HashMap<UUID, UUID>();
            while (rs.next()) {
                if (!("BUSINESS_COD_CASH_V1".equals(rs.getString("policy_version"))
                        || (cancellations!=null && "PERSONAL_COD_CASH_V1".equals(rs.getString("policy_version"))
                            && rs.getLong("amount_vnd")<=5_000_000))
                        || !"VND".equals(rs.getString("currency"))) throw new Unavailable();
                var due = new Obligation(id(rs,"organization_id"),id(rs,"shipment_id"),id(rs,"due_id"),
                        amount(rs,"amount_vnd"),posting(rs,"created_at"));
                obligations.add(due);
                var line = cash(rs,due);
                observations.add(new Observation(due.id(),line));
                var receipt = line.flatMap(Line::count);
                if (receipt.isPresent()) {
                    var cashier = id(rs,"cashier_id");
                    var previous = cashiers.putIfAbsent(receipt.get().receipt(),cashier);
                    if (previous != null && !previous.equals(cashier)) throw new Unavailable();
                }
            }
            if (cancellations != null && !obligations.isEmpty()) {
                var ids = obligations.stream().map(Obligation::shipment).collect(java.util.stream.Collectors.toSet());
                var excluded = cancellations.cancelled(reads.current(),java.util.Set.copyOf(ids));
                if (!ids.containsAll(excluded)) throw new Unavailable();
                for (int i=obligations.size()-1; i>=0; i--) {
                    if (!excluded.contains(obligations.get(i).shipment())) continue;
                    if (observations.get(i).line().isPresent()) throw new Unavailable();
                    obligations.remove(i);
                    observations.remove(i);
                }
            }
            // No open journal is not a verified zero balance.
            if (obligations.isEmpty()) throw new Unavailable();
            return new CashInput(List.copyOf(obligations), List.copyOf(observations), Map.copyOf(cashiers));
        }, organization,cutoff,day.date(),ownPeriod,ownPeriod,cutoff,cutoff);
    }

    static Optional<Line> cash(ResultSet rs, Obligation due) throws SQLException {
        var collection = id(rs,"cash_id");
        if (collection == null) return Optional.empty();
        if (!"TEST".equals(rs.getString("cash_env")) || !rs.getBoolean("cash_confirmed")
                || !"SIMULATED_CASH".equals(rs.getString("method"))) throw new Unavailable();
        var cash = new Collection(due.organization(),due.shipment(),due.id(),collection,
                id(rs,"courier_id"),amount(rs,"received_vnd"),posting(rs,"collected_at"));
        var request = id(rs,"request_id");
        if (request == null) return Optional.of(new Line(cash,Optional.empty(),Optional.empty()));
        if (!"TEST".equals(rs.getString("req_env"))) throw new Unavailable();
        var submission = new Submission(request,collection,id(rs,"submitter"),amount(rs,"due_vnd"),
                amount(rs,"declared_vnd"),posting(rs,"submitted"));
        var receipt = id(rs,"receipt_id");
        var counted = id(rs,"counted_cash");
        if ((receipt == null) != (counted == null)) throw new Unavailable();
        if (receipt == null) return Optional.of(new Line(cash,Optional.of(submission),Optional.empty()));
        var cashier = id(rs,"cashier_id");
        if (cashier == null || cashier.equals(new UUID(0,0)) || cashier.equals(cash.courier())
                || !"TEST".equals(rs.getString("tally_env"))) throw new Unavailable();
        var tally = new Count(receipt,request,counted,amount(rs,"counted_vnd"),amount(rs,"accepted_vnd"),
                Optional.ofNullable(id(rs,"discrepancy_id")),posting(rs,"counted"));
        if (amount(rs,"outstanding_vnd") != submission.dueVnd() - tally.acceptedVnd()
                || amount(rs,"excess_vnd") != tally.countedVnd() - tally.acceptedVnd()) throw new Unavailable();
        return Optional.of(new Line(cash,Optional.of(submission),Optional.of(tally)));
    }

    private static UUID id(ResultSet rs,String field) throws SQLException {
        return rs.getObject(field,UUID.class);
    }

    private static long amount(ResultSet rs,String field) throws SQLException {
        var value = rs.getLong(field);
        if (rs.wasNull()) throw new Unavailable();
        return value;
    }

    /** V91 and V96 post synchronously. Each of these facts has one DB-issued posting instant. */
    private static EvidenceTime posting(ResultSet rs,String field) throws SQLException {
        var stamp = rs.getTimestamp(field);
        if (stamp == null) throw new Unavailable();
        return new EvidenceTime(stamp.toInstant(),stamp.toInstant());
    }
}
