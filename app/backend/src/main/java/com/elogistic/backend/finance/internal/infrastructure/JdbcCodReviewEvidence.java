package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.Binding;
import com.elogistic.backend.finance.api.CodControlRevisions.Command;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V98.7. Private Finance composition for the isolated TEST cohort only. No fallback or default bean. */
final class JdbcCodReviewEvidence implements JdbcControlRevisions.Evidence {
    record Scope(UUID organization, UUID shipment, UUID obligation) {
        Scope { require(organization,shipment,obligation); }
    }
    record Document(UUID id, long version, String digest) {
        Document {
            require(id);
            if (version<1 || digest==null || !digest.matches("[a-f0-9]{64}") || digest.matches("0+"))
                throw new Unavailable();
        }
        @Override public String toString() { return "Document[redacted]"; }
    }
    record Roster(UUID collector, UUID submitter, UUID cashier, UUID closer, UUID approver, UUID payer) {
        Roster { require(collector,submitter,cashier,closer,approver,payer); }
        List<UUID> actors() {
            return java.util.stream.Stream.of(collector,submitter,cashier,closer,approver,payer)
                    .distinct().sorted().toList();
        }
    }
    record Controls(boolean disputed, boolean held, boolean restricted) {}
    record Balance(long charge, long paid, long deducted) {
        Balance {
            if (charge<1 || paid<0 || deducted<0 || paid>charge || deducted>charge-paid)
                throw new Unavailable();
        }
    }
    enum Kind { CONTROL, BALANCE, REVOKE }
    record Review(Scope scope, Document coverage, Document document, LocalDate day, UUID reviewer,
                  long previous, long controlPrior, Kind kind, Instant until, Controls controls, Balance balance, Roster roster) {
        Review {
            require(reviewer);
            if (scope==null || coverage==null || document==null || day==null || roster==null
                    || controlPrior<0 || previous<1 || previous==Long.MAX_VALUE || kind==null
                    || (kind==Kind.CONTROL)!=(controls!=null) || (kind==Kind.BALANCE)!=(balance!=null)
                    || (kind!=Kind.REVOKE)!=(until!=null) || (until!=null && until.getNano()%1000!=0))
                throw new Unavailable();
        }
        @Override public String toString() { return "Review[redacted]"; }
    }
    /** Owning locked source. No client values. Pin exclusive coverage, backing records, reviewer
     * mandate, underlying identities and the roster privately through commit, also on reads.
     * The public Identity callback is only usable while it is open. */
    interface Source {
        Document booking(Object resource, Scope scope);
        Review verified(Object resource, Binding binding, UUID document, long version);
    }
    record Receipt(UUID id, long revision) {}
    private final Source source;
    private final ReconciliationReadTransaction transactions;
    private final JdbcTemplate jdbc;

    JdbcCodReviewEvidence(DataSource ds, String environment, Source source) {
        this.source=Objects.requireNonNull(source);
        transactions=new ReconciliationReadTransaction(ds,environment);
        jdbc=new JdbcTemplate(ds);
        jdbc.setQueryTimeout(5);
    }

    void bindFresh(Scope scope) {
        var holder=transactions.current();
        try {
            var connection=holder.getConnection();
            if (!transactions.bound(holder,connection)) throw new Unavailable();
            var origin=source.booking(holder,scope);
            if (origin==null || !transactions.bound(holder,connection)) throw new Unavailable();
            if (jdbc.update("""
                INSERT INTO finance.cod_review_evidence
                    (id,organization_id,shipment_id,obligation_id,environment,policy_version,
                     revision,kind,source_id,source_version,source_digest)
                VALUES (?,?,?,?,'TEST','DEC-19',1,'COVERAGE',?,?,decode(?,'hex'))
                """,UUID.randomUUID(),scope.organization(),scope.shipment(),scope.obligation(),
                    origin.id(),origin.version(),origin.digest())!=1
                    || !origin.equals(source.booking(holder,scope)) || !transactions.bound(holder,connection))
                throw new Unavailable();
        } catch (RuntimeException | Error ex) { holder.setRollbackOnly(); throw ex; }
    }

    Receipt record(CodCaseAccess access, Command command) {
        return execute(access,command,command.binding().operation()==CodCaseAccess.Operation.CONFIRM);
    }

    /** Recovery cannot append, including when the original key is absent. */
    Receipt receipt(CodCaseAccess access, Command command) {
        if(command.binding().operation()!=CodCaseAccess.Operation.RECEIPT)throw new SecurityException();
        return execute(access,command,false);
    }

    private Receipt execute(CodCaseAccess access,Command command,boolean allowAppend) {
        var holder=transactions.current();
        try {
            var b=command.binding();
            var connection=holder.getConnection();
            if (!transactions.bound(holder,connection)) throw new Unavailable();
            var actor=access.requireCurrent(holder,b);
            if (actor==null || !actor.binding().equals(b)) throw new SecurityException();
            lock("review-key/"+actor.actorId()+"/"+b.originalKey());
            var proof=verify(holder,command);
            if (!proof.reviewer().equals(actor.actorId()) || proof.roster().actors().contains(actor.actorId()))
                throw new SecurityException();
            access.requireDistinct(holder,b,proof.roster().actors());
            if (!transactions.bound(holder,connection) || !actor.equals(access.requireCurrent(holder,b))
                    || !transactions.bound(holder,connection)) throw new SecurityException();
            Runnable authorize=()->{
                if (!transactions.bound(holder,connection)
                        || !proof.equals(source.verified(holder,b,command.evidence(),command.evidenceVersion()))
                        || !transactions.bound(holder,connection) || !actor.equals(access.requireCurrent(holder,b))
                        || !transactions.bound(holder,connection)) throw new SecurityException();
            };
            Receipt result;
            try {
                var existing=jdbc.query("""
                    SELECT id,revision,source_id,source_version,organization_id,case_id,case_version
                    FROM finance.cod_review_evidence WHERE actor_id=? AND original_key=?
                    """,(r,n)-> {
                        if (!command.evidence().equals(r.getObject(3)) || command.evidenceVersion()!=r.getLong(4)
                                || !b.scopeId().equals(r.getObject(5)) || !b.caseId().equals(r.getObject(6))
                                || b.revision()!=r.getLong(7)) throw new Conflict();
                        return new Receipt(r.getObject(1,UUID.class),r.getLong(2));
                    },actor.actorId(),b.originalKey());
                if (existing.isEmpty()) {
                    if (!allowAppend || b.operation()!=CodCaseAccess.Operation.CONFIRM) throw new Unavailable();
                    result=append(proof,actor);
                } else result=existing.getFirst();
                requireLive(holder,proof,result);
            } catch (Conflict | Unavailable denied) {
                authorize.run();
                throw denied;
            }
            authorize.run();
            return result;
        } catch (RuntimeException | Error ex) { holder.setRollbackOnly(); throw ex; }
    }

    private Receipt append(Review p, CodCaseAccess.Assignment actor) {
        var s=p.scope();
        var b=actor.binding();
        var c=p.controls();
        var a=p.balance();
        var id=UUID.randomUUID();
        if (jdbc.update("""
            INSERT INTO finance.cod_review_evidence
                (id,organization_id,shipment_id,obligation_id,environment,policy_version,
                 revision,kind,source_id,source_version,source_digest,actor_id,assignment_id,assignment_version,
                 case_id,case_version,original_key,business_date,valid_until,
                 disputed,held,restricted,charge_vnd,paid_vnd,deducted_vnd)
            VALUES (?,?,?,?,'TEST','DEC-19',?,?,?,?,decode(?,'hex'),?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,id,s.organization(),s.shipment(),s.obligation(),p.previous()+1,p.kind().name(),
                p.document().id(),p.document().version(),p.document().digest(),actor.actorId(),actor.assignmentId(),
                actor.version(),b.caseId(),b.revision(),b.originalKey(),p.day(),p.until()==null?null:Timestamp.from(p.until()),
                c==null?null:c.disputed(),c==null?null:c.held(),c==null?null:c.restricted(),
                a==null?null:a.charge(),a==null?null:a.paid(),a==null?null:a.deducted())!=1) throw new Unavailable();
        return new Receipt(id,p.previous()+1);
    }

    private Review verify(ConnectionHolder holder, Command command) {
        var b=command.binding();
        lock("org/"+b.scopeId());
        var p=source.verified(holder,b,command.evidence(),command.evidenceVersion());
        if (p==null || !b.scopeId().equals(p.scope().organization())
                || !command.evidence().equals(p.document().id())
                || command.evidenceVersion()!=p.document().version()) throw new Unavailable();
        var s=p.scope();
        lock("obligation/"+s.obligation());
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT FROM finance.cod_review_evidence
             WHERE obligation_id=? AND organization_id=? AND shipment_id=? AND kind='COVERAGE'
               AND source_id=? AND source_version=? AND source_digest=decode(?,'hex'))
            """,Boolean.class,s.obligation(),s.organization(),s.shipment(),
                p.coverage().id(),p.coverage().version(),p.coverage().digest()))) throw new Unavailable();
        return p;
    }

    private void requireLive(ConnectionHolder holder, Review p, Receipt receipt) {
        var owner=Thread.currentThread();
        var connection=holder.getConnection();
        Runnable check=()->{
            if (Thread.currentThread()!=owner || !transactions.bound(holder,connection)
                    || receipt.revision()!=p.previous()+1 || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM finance.cod_review_evidence e
                 WHERE e.id=? AND e.obligation_id=? AND e.revision=? AND e.kind=? AND e.actor_id=?
                   AND e.source_id=? AND e.source_version=? AND e.source_digest=decode(?,'hex')
                   AND e.business_date=? AND e.valid_until IS NOT DISTINCT FROM ?::timestamptz
                   AND (e.kind='REVOKE' OR e.valid_until>clock_timestamp())
                   AND e.disputed IS NOT DISTINCT FROM ?::boolean AND e.held IS NOT DISTINCT FROM ?::boolean
                   AND e.restricted IS NOT DISTINCT FROM ?::boolean AND e.charge_vnd IS NOT DISTINCT FROM ?::bigint
                   AND e.paid_vnd IS NOT DISTINCT FROM ?::bigint AND e.deducted_vnd IS NOT DISTINCT FROM ?::bigint
                   AND NOT EXISTS (SELECT FROM finance.cod_review_evidence r
                     WHERE r.obligation_id=e.obligation_id AND r.revision>e.revision AND r.kind='REVOKE')
                   AND (e.kind<>'BALANCE' OR EXISTS (SELECT FROM finance.cod_review_evidence c
                     WHERE c.obligation_id=e.obligation_id AND c.revision=e.revision-1 AND c.kind='CONTROL'
                       AND c.valid_until>clock_timestamp())))
                """,Boolean.class,receipt.id(),p.scope().obligation(),receipt.revision(),p.kind().name(),p.reviewer(),
                   p.document().id(),p.document().version(),p.document().digest(),p.day(),
                   p.until()==null?null:Timestamp.from(p.until()),
                   p.controls()==null?null:p.controls().disputed(),p.controls()==null?null:p.controls().held(),
                   p.controls()==null?null:p.controls().restricted(),p.balance()==null?null:p.balance().charge(),
                   p.balance()==null?null:p.balance().paid(),p.balance()==null?null:p.balance().deducted())))
                throw new Unavailable();
        };
        check.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw new Unavailable();
                check.run();
            }
        });
    }

    @Override public JdbcControlRevisions.Decision lock(Object resource, Command command) {
        var holder=transactions.current();
        if (resource!=holder || !transactions.bound(holder,holder.getConnection())) throw new Unavailable();
        var p=verify(holder,command);
        var b=command.binding();
        if (p.kind()!=Kind.CONTROL) throw new Unavailable();
        var rows=jdbc.query("""
            SELECT id,revision FROM finance.cod_review_evidence WHERE source_id=? AND source_version=?
                AND case_id=? AND case_version=? AND organization_id=?
            """,(r,n)->new Receipt(r.getObject(1,UUID.class),r.getLong(2)),
            command.evidence(),command.evidenceVersion(),b.caseId(),b.revision(),b.scopeId());
        if (rows.size()!=1) throw new Unavailable();
        requireLive(holder,p,rows.getFirst());
        var c=p.controls();
        return new JdbcControlRevisions.Decision(b.scopeId(),b.caseId(),b.revision(),p.reviewer(),
                command.evidence(),command.evidenceVersion(),Optional.of(p.scope().obligation()),
                p.controlPrior(),p.until(),c.disputed(),c.held(),c.restricted(),java.util.Set.copyOf(p.roster().actors()));
    }

    /** Re-read the committed control at close. Historical closed snapshots keep their original proof. */
    void requireControl(Object resource, Scope scope, LocalDate day, UUID control) {
        var holder=transactions.current();
        var connection=holder.getConnection();
        var owner=Thread.currentThread();
        if (resource!=holder) throw new Unavailable();
        lock("org/"+scope.organization());
        lock("obligation/"+scope.obligation());
        Runnable check=()->{
            if (Thread.currentThread()!=owner || holder!=transactions.current() || connection!=holder.getConnection()
                    || !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT FROM finance.cod_control_revision c
                    JOIN finance.cod_review_evidence e ON e.source_id=c.evidence_id
                      AND e.source_version=c.evidence_version AND e.actor_id=c.actor_id
                      AND e.organization_id=c.organization_id AND e.obligation_id=c.obligation_id
                      AND e.kind='CONTROL' AND e.valid_until=c.valid_until
                      AND (e.disputed,e.held,e.restricted)=(c.disputed,c.held,c.restricted)
                    WHERE c.id=? AND c.organization_id=? AND c.obligation_id=? AND e.shipment_id=?
                      AND e.business_date=? AND e.valid_until>clock_timestamp()
                      AND e.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                      AND c.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                      AND NOT EXISTS (SELECT FROM finance.cod_review_evidence r WHERE r.kind='REVOKE'
                          AND r.obligation_id=e.obligation_id AND r.revision>e.revision))
                """,Boolean.class,control,scope.organization(),scope.obligation(),scope.shipment(),day)))
                throw new Unavailable();
        };
        check.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) { check.run(); }
        });
    }

    private void lock(String suffix) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (rs,n)->0,"finance.reconciliation/v1/"+suffix);
    }
    private static void require(UUID... ids) {
        for (var id:ids) if (id==null || id.equals(new UUID(0,0))) throw new Unavailable();
    }
}
