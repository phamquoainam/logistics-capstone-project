package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodDiscrepancyResolutions;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.sql.Timestamp;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V97.2 isolated TEST. Uses the original discrepancy source and both immutable cash receipts. */
final class JdbcDiscrepancyResolutions implements CodDiscrepancyResolutions {
    private final ReconciliationReadTransaction transactions;
    private final JdbcTemplate jdbc;
    private record Origin(UUID obligation, UUID shift) {}
    private record Proof(UUID source, UUID correctingReceipt, List<UUID> parties) {
        @Override public String toString() { return "ResolutionProof[redacted]"; }
    }

    JdbcDiscrepancyResolutions(DataSource source, String environment) {
        transactions = new ReconciliationReadTransaction(source,environment);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Receipt resolve(CodCaseAccess access, Command command) {
        return execute(access,command,Operation.CONFIRM);
    }
    @Override public Receipt receipt(CodCaseAccess access, Command command) {
        return execute(access,command,Operation.RECEIPT);
    }

    private Receipt execute(CodCaseAccess access, Command command, Operation op) {
        var holder = transactions.current();
        var connection = holder.getConnection();
        try {
            var b = command.binding();
            if (op!=b.operation() || !transactions.bound(holder,connection)
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw new SecurityException();
            var reviewer = access.requireCurrent(holder,b);
            if (reviewer==null || !b.equals(reviewer.binding())) throw new SecurityException();
            lock("reconciliation/v1/org/"+b.scopeId());
            var origins = jdbc.query("""
                SELECT d.obligation_id,c.shift_id FROM finance.cod_discrepancy_revision d
                  JOIN finance.cod_obligation o ON o.id=d.obligation_id
                  JOIN finance.cod_discrepancy_correction c ON c.case_id=d.case_id AND c.previous_id IS NOT NULL
                 WHERE d.case_id=? AND d.revision=1 AND d.decision='OPEN' AND d.source_version=1
                   AND o.organization_id=? AND o.environment='TEST'
                """,(rs,n)->new Origin(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class)),b.caseId(),b.scopeId());
            if (origins.size()!=1) throw new Unavailable();
            var origin = origins.getFirst();
            lock("remittance/v1/shift/"+origin.shift());
            lock("reconciliation/v1/obligation/"+origin.obligation());
            lock("reconciliation/v1/case/"+b.caseId());
            lock("reconciliation/v1/resolution/"+reviewer.actorId()+"/"+b.originalKey());
            var proof = evidence(b,origin);
            if (proof.parties().contains(reviewer.actorId())) throw new SecurityException();
            access.requireDistinct(holder,b,proof.parties());
            if (!transactions.bound(holder,connection) || !reviewer.equals(access.requireCurrent(holder,b)))
                throw new SecurityException();
            Receipt receipt;
            try {
                receipt = recover(reviewer,command);
                if (receipt==null) {
                    if (op==Operation.RECEIPT) throw new Unavailable();
                    if (!proof.correctingReceipt().equals(command.correctingReceiptId())) throw new Conflict();
                    receipt = append(reviewer,command,origin,proof);
                }
            } finally {
                if (!transactions.bound(holder,connection) || !reviewer.equals(access.requireCurrent(holder,b)))
                    throw new SecurityException();
            }
            return receipt;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Proof evidence(Binding b, Origin origin) {
        var rows = jdbc.query("""
            SELECT d.source_ref,z.id,c.courier_id,t.cashier_id,a.actor_id,z.actor_id
              FROM finance.cod_discrepancy_revision d
              JOIN finance.cod_discrepancy_correction z ON z.case_id=d.case_id
              JOIN finance.cod_discrepancy_correction a ON a.id=z.previous_id AND a.case_id=z.case_id
              JOIN finance.cod_collection c ON c.id=z.collection_id AND c.obligation_id=d.obligation_id
              JOIN finance.cod_count_item k ON k.request_id=z.request_id AND k.collection_id=z.collection_id
              JOIN finance.cod_count_receipt t ON t.request_id=k.request_id
              JOIN finance.cod_remittance_request r ON r.id=t.request_id AND r.courier_id=c.courier_id
              JOIN finance.cod_remittance_item i ON i.collection_id=k.collection_id AND i.request_id=r.id
              JOIN finance.cod_cashier_shift_revision h ON h.shift_id=z.shift_id AND h.revision=z.shift_version
             WHERE d.case_id=? AND d.revision=1 AND d.obligation_id=? AND d.source_ref=k.discrepancy_id
               AND d.decision='OPEN' AND d.source_version=1 AND z.shift_id=?
               AND z.organization_id=? AND a.organization_id=z.organization_id AND a.previous_id IS NULL
               AND z.station_id=h.station_id AND a.station_id=z.station_id AND a.shift_id=z.shift_id
               AND a.shift_version=z.shift_version AND a.request_id=z.request_id AND a.collection_id=z.collection_id
               AND a.source_revision=1 AND z.source_revision=1 AND a.actor_id<>z.actor_id
               AND c.environment='TEST' AND r.environment='TEST' AND t.environment='TEST'
               AND h.environment='TEST' AND h.shift_action='OPEN' AND NOT h.closed
               AND c.cash_confirmed AND c.method='SIMULATED_CASH' AND c.courier_id<>t.cashier_id
               AND a.recorded_at<=z.recorded_at AND a.amount_vnd=z.amount_vnd AND z.amount_vnd>0
               AND c.received_vnd=i.due_vnd AND i.declared_vnd=i.due_vnd
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND z.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND ((a.action='SUBMIT_SHORTAGE' AND z.action='ACCEPT_SHORTAGE'
                   AND a.actor_id=c.courier_id AND z.actor_id=h.cashier_id
                   AND k.accepted_vnd=k.counted_vnd AND k.outstanding_vnd=z.amount_vnd
                   AND k.excess_vnd=0 AND i.due_vnd-k.accepted_vnd=z.amount_vnd)
                 OR (a.action='ISSUE_EXCESS' AND z.action='ACK_EXCESS'
                   AND a.actor_id=h.cashier_id AND z.actor_id=c.courier_id
                   AND k.accepted_vnd=i.due_vnd AND k.excess_vnd=z.amount_vnd
                   AND k.outstanding_vnd=0 AND k.counted_vnd-i.due_vnd=z.amount_vnd))
            """,(rs,n)-> {
                var parties = new TreeSet<UUID>();
                for (int column=3;column<=6;column++) parties.add(rs.getObject(column,UUID.class));
                return new Proof(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),List.copyOf(parties));
            },b.caseId(),origin.obligation(),origin.shift(),b.scopeId());
        if (rows.size()!=1) throw new Unavailable();
        return rows.getFirst();
    }

    private Receipt recover(Assignment reviewer, Command command) {
        var b = reviewer.binding();
        var rows = jdbc.query("""
            SELECT id,case_id,revision,decision,correcting_receipt_id,recorded_at,
                   xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid committed_row
              FROM finance.cod_discrepancy_revision WHERE actor_id=? AND original_key=?
            """,(rs,n)->{
                if (!rs.getBoolean("committed_row")) throw new Unavailable();
                if (!b.caseId().equals(rs.getObject("case_id",UUID.class)) || !"RESOLVED".equals(rs.getString("decision"))
                        || !command.correctingReceiptId().equals(rs.getObject("correcting_receipt_id",UUID.class)))
                    throw new Conflict();
                return new Receipt(b.caseId(),rs.getLong("revision"),rs.getObject("id",UUID.class),
                        rs.getTimestamp("recorded_at").toInstant());
            },reviewer.actorId(),b.originalKey());
        if (rows.size()>1) throw new Unavailable();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Receipt append(Assignment reviewer, Command command, Origin origin, Proof proof) {
        var b = reviewer.binding();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT NOT EXISTS (SELECT 1 FROM finance.cod_discrepancy_revision WHERE case_id=? AND revision>1)
                """,Boolean.class,b.caseId()))) throw new Conflict();
        var id = UUID.randomUUID();
        if (jdbc.update("""
            INSERT INTO finance.cod_discrepancy_revision
              (id,case_id,revision,obligation_id,source_ref,source_version,reason_code,decision,
               correcting_receipt_id,actor_id,original_key,audit_id)
            VALUES (?,?,2,?,?,1,'DISCREPANCY','RESOLVED',?,?,?,?)
            """,id,b.caseId(),origin.obligation(),proof.source(),command.correctingReceiptId(),reviewer.actorId(),
                b.originalKey(),UUID.randomUUID())!=1) throw new Unavailable();
        var stamp = jdbc.queryForObject("SELECT recorded_at FROM finance.cod_discrepancy_revision WHERE id=?",
                Timestamp.class,id);
        if (stamp==null) throw new Unavailable();
        return new Receipt(b.caseId(),2,id,stamp.toInstant());
    }

    private void lock(String suffix) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",(rs,n)->0,"finance."+suffix);
    }
}
