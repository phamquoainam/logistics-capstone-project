package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodCorrections;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import com.elogistic.backend.finance.internal.domain.CodCorrectionCase;
import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import com.elogistic.backend.finance.internal.domain.CodRemittanceReport.Obligation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Two independent receipts against V96. No registration or default evidence provider. */
final class JdbcCodCorrections implements CodCorrections {
    record Scope(UUID organization, UUID obligation, UUID shift, long shiftVersion,
                 Optional<UUID> verifiedExcessOwner) {
        Scope {
            if (invalid(organization) || invalid(obligation) || invalid(shift) || shiftVersion < 1
                    || verifiedExcessOwner == null || verifiedExcessOwner.filter(JdbcCodCorrections::invalid).isPresent())
                throw new Unavailable();
        }
        @Override public String toString() { return "CorrectionScope[redacted]"; }
    }

    interface Evidence {
        // Read only to locate the ordered locks. No authorization or amount may be inferred here.
        Scope locate(Object resource, Binding binding);
        // Authenticate the locked case and physical proof, including excess ownership, or deny.
        // Keep private commit guards. A receipt lookup does not require another cash movement.
        Scope verify(Object resource, Binding binding, Offer item, boolean recovery);
    }

    private record Item(CodCorrectionCase issue, UUID request, Instant endsAt, UUID originalCashier) {}
    private final ReconciliationReadTransaction transactions;
    private final JdbcTemplate jdbc;
    private final Evidence evidence;

    JdbcCodCorrections(DataSource source, String environment, Evidence evidence) {
        transactions = new ReconciliationReadTransaction(source,environment);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.evidence = Objects.requireNonNull(evidence);
    }

    @Override public Offer preview(CodCaseAccess access, Binding binding) {
        return execute(access,binding,null,Operation.PREVIEW,null).offer();
    }
    @Override public Offer previewCollection(CodCaseAccess access, Binding binding, UUID collectionId) {
        if (binding.action()!=Action.COD_CORRECTION_COURIER || invalid(collectionId)) throw new SecurityException();
        return execute(access,binding,null,Operation.PREVIEW,collectionId).offer();
    }
    @Override public Receipt confirm(CodCaseAccess access, Command command) {
        return execute(access,command.binding(),command.expected(),Operation.CONFIRM,null).receipt();
    }
    @Override public Receipt receipt(CodCaseAccess access, Command command) {
        return execute(access,command.binding(),command.expected(),Operation.RECEIPT,null).receipt();
    }

    private record Result(Offer offer, Receipt receipt) {}

    private Result execute(CodCaseAccess access, Binding binding, Offer expected, Operation operation,
                           UUID selectedCollection) {
        var holder = transactions.current();
        var connection = holder.getConnection();
        try {
            if (binding.operation()!=operation || binding.revision()!=1 || !transactions.bound(holder,connection)
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || binding.action()!=Action.COD_CORRECTION_COURIER && binding.action()!=Action.COD_CORRECTION_CASHIER)
                throw new SecurityException();
            var assignment = access.requireCurrent(holder,binding);
            if (assignment == null || !binding.equals(assignment.binding())) throw new SecurityException();
            var actor = assignment.actorId();
            var scope = evidence.locate(holder,binding);
            if (scope == null) throw new Unavailable();
            lock("reconciliation/v1/org/" + scope.organization());
            lock("remittance/v1/shift/" + scope.shift());
            lock("reconciliation/v1/obligation/" + scope.obligation());
            lock("reconciliation/v1/case/" + binding.caseId());
            if (expected != null) lock("reconciliation/v1/correction/" + actor + "/" + binding.originalKey());

            var item = load(binding,scope,selectedCollection);
            var issue = item.issue();
            var courier = issue.original().collection().courier();
            if (!actor.equals(binding.action()==Action.COD_CORRECTION_COURIER ? courier : issue.cashier()))
                throw new SecurityException();
            var parties = new TreeSet<>(List.of(courier,issue.cashier(),item.originalCashier()));
            parties.remove(actor);
            access.requireDistinct(holder,binding,List.copyOf(parties));
            var prior = expected == null ? null : original(binding,actor,expected,scope,item);
            if (operation==Operation.RECEIPT && prior==null) throw new Unavailable();
            var previous = prior == null ? predecessor(binding,scope,item) : Optional.<Receipt>empty();
            var offer = prior == null ? issue.next(previous) : prior.item();
            if (selectedCollection!=null && (offer.step().permission!=binding.action()
                    || !selectedCollection.equals(offer.collectionId()))) throw new Unavailable();
            if (offer.step().permission!=binding.action() || !actor.equals(issue.actor(offer.step())))
                throw new SecurityException();
            if (expected!=null && !offer.equals(expected)) throw new Conflict();
            if (!scope.equals(evidence.verify(holder,binding,offer,prior!=null))) throw new Unavailable();
            if (!transactions.bound(holder,connection) || !assignment.equals(access.requireCurrent(holder,binding)))
                throw new SecurityException();
            if (prior==null) {
                requireOpen(scope,item);
                if (operation==Operation.CONFIRM)
                    prior = append(binding,actor,scope,item,offer,previous.map(Receipt::receiptId).orElse(null));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        if (readOnly || !transactions.bound(holder,connection)) throw new Unavailable();
                        requireOpen(scope,item);
                    }
                });
            }
            if (!transactions.bound(holder,connection) || !assignment.equals(access.requireCurrent(holder,binding)))
                throw new SecurityException();
            return new Result(offer,prior);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private Item load(Binding b, Scope s, UUID selectedCollection) {
        var items = jdbc.query("""
            SELECT o.id due_id,o.shipment_id,o.organization_id,o.created_at,o.amount_vnd,
                   c.id cash_id,c.environment cash_env,c.courier_id,c.received_vnd,c.collected_at,c.cash_confirmed,c.method,
                   i.request_id,i.due_vnd,i.declared_vnd,r.environment req_env,r.courier_id submitter,r.recorded_at submitted,
                   t.id receipt_id,t.environment tally_env,t.cashier_id,t.recorded_at counted,
                   k.collection_id counted_cash,k.counted_vnd,k.accepted_vnd,k.outstanding_vnd,k.excess_vnd,k.discrepancy_id,
                   d.source_ref,h.cashier_id assigned,h.ends_at
              FROM finance.cod_discrepancy_revision d
              JOIN finance.cod_obligation o ON o.id=d.obligation_id
              JOIN finance.cod_collection c ON c.obligation_id=o.id
              JOIN finance.cod_count_item k ON k.collection_id=c.id AND k.discrepancy_id=d.source_ref
              JOIN finance.cod_remittance_item i ON i.collection_id=k.collection_id AND i.request_id=k.request_id
              JOIN finance.cod_remittance_request r ON r.id=k.request_id
              JOIN finance.cod_count_receipt t ON t.request_id=r.id
              JOIN finance.cod_cashier_shift_revision a ON a.shift_id=r.shift_id AND a.revision=r.shift_version
              JOIN finance.cod_cashier_shift_revision h ON h.station_id=a.station_id
             WHERE d.case_id=? AND d.revision=1 AND d.decision='OPEN' AND d.source_version=1
               AND (?::uuid IS NULL OR (c.id=? AND NOT EXISTS (
                   SELECT 1 FROM finance.cod_discrepancy_revision resolved
                    WHERE resolved.case_id=d.case_id AND resolved.revision>1)))
               AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
               AND o.organization_id=? AND o.id=? AND o.environment='TEST' AND o.currency='VND'
               AND o.policy_version IN ('BUSINESS_COD_CASH_V1','PERSONAL_COD_CASH_V1') AND o.amount_vnd=c.received_vnd
               AND a.station_id=? AND a.environment='TEST' AND h.shift_id=? AND h.revision=?
               AND h.environment='TEST' AND h.shift_action='OPEN' AND NOT h.closed
            """,(rs,n) -> {
                var at = rs.getTimestamp("created_at").toInstant();
                var due = new Obligation(s.organization(),rs.getObject("shipment_id",UUID.class),s.obligation(),
                        rs.getLong("amount_vnd"),new EvidenceTime(at,at));
                var line = JdbcReconciliationJournal.cash(rs,due).orElseThrow(Unavailable::new);
                var issue = new CodCorrectionCase(b.caseId(),rs.getObject("source_ref",UUID.class),line,
                        rs.getObject("assigned",UUID.class),s.verifiedExcessOwner());
                return new Item(issue,rs.getObject("request_id",UUID.class),rs.getTimestamp("ends_at").toInstant(),
                        rs.getObject("cashier_id",UUID.class));
            },b.caseId(),selectedCollection,selectedCollection,s.organization(),s.obligation(),b.scopeId(),
                    s.shift(),s.shiftVersion());
        if (items.size()!=1) throw new Unavailable();
        return items.getFirst();
    }

    private void requireOpen(Scope s, Item item) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision h
                  WHERE h.shift_id=? AND h.revision=? AND h.starts_at<=clock_timestamp() AND clock_timestamp()<?
                    AND NOT EXISTS (SELECT 1 FROM finance.cod_cashier_shift_revision n
                                     WHERE n.shift_id=h.shift_id AND n.revision>h.revision)
                    AND NOT EXISTS (SELECT 1 FROM finance.cod_discrepancy_revision d
                                     WHERE d.case_id=? AND d.revision>1))
                """,Boolean.class,s.shift(),s.shiftVersion(),Timestamp.from(item.endsAt()),item.issue().id())))
            throw new Unavailable();
    }

    private Optional<Receipt> predecessor(Binding b, Scope scope, Item item) {
        var rows = jdbc.query("""
            SELECT id,collection_id,amount_vnd,action,recorded_at,actor_id,shift_id,shift_version,
                   request_id,previous_id,xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid committed_row
              FROM finance.cod_discrepancy_correction WHERE case_id=?
            """,(rs,n) -> {
                var step = Step.valueOf(rs.getString("action"));
                if (rs.getObject("previous_id")!=null || !rs.getBoolean("committed_row")
                        || !scope.shift().equals(rs.getObject("shift_id",UUID.class))
                        || scope.shiftVersion()!=rs.getLong("shift_version")
                        || !item.request().equals(rs.getObject("request_id",UUID.class))
                        || !item.issue().actor(step).equals(rs.getObject("actor_id",UUID.class)))
                    throw new Unavailable();
                var offer = new Offer(b.caseId(),1,rs.getObject("collection_id",UUID.class),rs.getLong("amount_vnd"),step);
                return new Receipt(offer,rs.getObject("id",UUID.class),rs.getTimestamp("recorded_at").toInstant());
            },b.caseId());
        if (rows.size()>1) throw new Unavailable();
        return rows.stream().findFirst();
    }

    private Receipt original(Binding b, UUID actor, Offer offer, Scope scope, Item item) {
        var rows = jdbc.query("""
            SELECT id,content_digest,recorded_at,organization_id,station_id,shift_id,shift_version,request_id,
                   collection_id,action,amount_vnd,case_id,xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid committed_row
              FROM finance.cod_discrepancy_correction WHERE actor_id=? AND original_key=?
            """,(rs,n) -> {
                if (!rs.getBoolean("committed_row")) throw new Unavailable();
                if (!MessageDigest.isEqual(rs.getBytes("content_digest"),digest(b,offer))) throw new Conflict();
                if (!scope.shift().equals(rs.getObject("shift_id",UUID.class))
                        || scope.shiftVersion()!=rs.getLong("shift_version")
                        || !item.request().equals(rs.getObject("request_id",UUID.class))
                        || !scope.organization().equals(rs.getObject("organization_id",UUID.class))
                        || !b.scopeId().equals(rs.getObject("station_id",UUID.class))
                        || !offer.caseId().equals(rs.getObject("case_id",UUID.class))
                        || !offer.collectionId().equals(rs.getObject("collection_id",UUID.class))
                        || offer.differenceVnd()!=rs.getLong("amount_vnd")
                        || !offer.step().name().equals(rs.getString("action"))) throw new Unavailable();
                return new Receipt(offer,rs.getObject("id",UUID.class),rs.getTimestamp("recorded_at").toInstant());
            },actor,b.originalKey());
        if (rows.size()>1) throw new Unavailable();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Receipt append(Binding b, UUID actor, Scope s, Item item, Offer offer, UUID previous) {
        var id = UUID.randomUUID();
        if (jdbc.update("""
            INSERT INTO finance.cod_discrepancy_correction
              (id,case_id,source_revision,request_id,collection_id,organization_id,station_id,shift_id,shift_version,
               action,actor_id,amount_vnd,original_key,content_digest,audit_id,previous_id)
            VALUES (?,?,1,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,b.caseId(),item.request(),offer.collectionId(),s.organization(),b.scopeId(),s.shift(),s.shiftVersion(),
                offer.step().name(),actor,offer.differenceVnd(),b.originalKey(),digest(b,offer),UUID.randomUUID(),previous)!=1)
            throw new Unavailable();
        var at = jdbc.queryForObject("SELECT recorded_at FROM finance.cod_discrepancy_correction WHERE id=?",
                Timestamp.class,id);
        if (at==null) throw new Unavailable();
        return new Receipt(offer,id,at.toInstant());
    }

    private static byte[] digest(Binding b, Offer offer) {
        var content = "CORRECTION/v1/"+b.scopeId()+"/"+offer.caseId()+"/"+offer.caseRevision()+"/"
                +offer.collectionId()+"/"+offer.step()+"/"+offer.differenceVnd();
        try { return MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.US_ASCII)); }
        catch (java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }

    private static boolean invalid(UUID id) { return id == null || id.equals(new UUID(0,0)); }

    private void lock(String suffix) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (rs,n) -> 0,"finance."+suffix);
    }
}
