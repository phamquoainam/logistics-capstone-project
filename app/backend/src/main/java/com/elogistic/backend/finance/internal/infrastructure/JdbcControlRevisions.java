package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodControlRevisions;
import com.elogistic.backend.finance.api.CodCaseAccess;
import com.elogistic.backend.finance.api.CodCaseAccess.*;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Conflict;
import com.elogistic.backend.finance.api.CodReconciliationReceipts.Unavailable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** V97.1 TEST only. No bean or implicit evidence source. */
final class JdbcControlRevisions implements CodControlRevisions {
    /** Returned only by the locked Finance case source, never mapped from a request. */
    record Decision(UUID organization, UUID caseId, long caseRevision, UUID reviewer, UUID evidence, long evidenceVersion,
                    Optional<UUID> obligation, long expectedRevision, Instant validUntil,
                    boolean disputed, boolean held, boolean restricted, Set<UUID> participants) {
        Decision {
            if (invalid(organization) || invalid(caseId) || invalid(reviewer) || invalid(evidence) || caseRevision < 1
                    || evidenceVersion < 1 || obligation == null || obligation.filter(JdbcControlRevisions::invalid).isPresent()
                    || expectedRevision < 0 || expectedRevision == Long.MAX_VALUE || validUntil == null
                    || validUntil.getNano() % 1000 != 0 || participants == null || participants.isEmpty()
                    || participants.stream().anyMatch(JdbcControlRevisions::invalid)) throw new Unavailable();
            participants = Set.copyOf(participants);
        }
        @Override public String toString() { return "ControlDecision[redacted]"; }
    }

    interface Evidence {
        // Authenticate the independent evidence, including the full cash, close and payout roster.
        // Lock its scope and retain private currentness checks until commit on this resource.
        Decision lock(Object resource, Command command);
    }

    private final ReconciliationReadTransaction transactions;
    private final JdbcTemplate jdbc;
    private final Evidence evidence;

    JdbcControlRevisions(DataSource source, String environment, Evidence evidence) {
        transactions = new ReconciliationReadTransaction(source,environment);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        this.evidence = Objects.requireNonNull(evidence);
    }

    @Override public Receipt record(CodCaseAccess access, Command command) {
        return perform(access, command, Operation.CONFIRM);
    }

    @Override public Receipt receipt(CodCaseAccess access, Command command) {
        return perform(access, command, Operation.RECEIPT);
    }

    private Receipt perform(CodCaseAccess access, Command command, Operation operation) {
        var holder = transactions.current();
        var connection = holder.getConnection();
        try {
            var b = command.binding();
            if (operation != b.operation() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || !transactions.bound(holder,connection)) throw new SecurityException();
            var actor = access.requireCurrent(holder,b);
            if (actor == null || !b.equals(actor.binding())) throw new SecurityException();
            lock("control-key/" + actor.actorId() + "/" + b.originalKey());
            lock("org/" + b.scopeId());
            var decision = evidence.lock(holder,command);
            if (decision == null || !decision.organization().equals(b.scopeId()) || !decision.caseId().equals(b.caseId())
                    || decision.caseRevision() != b.revision() || !decision.evidence().equals(command.evidence())
                    || decision.evidenceVersion() != command.evidenceVersion()) throw new Unavailable();
            if (!decision.reviewer().equals(actor.actorId()) || decision.participants().contains(actor.actorId()))
                throw new SecurityException();
            decision.obligation().ifPresent(id -> lock("obligation/" + id));
            access.requireDistinct(holder,b,decision.participants().stream().sorted().toList());
            Runnable authorize = () -> {
                if (!transactions.bound(holder,connection) || !actor.equals(access.requireCurrent(holder,b))
                        || !transactions.bound(holder,connection)) throw new SecurityException();
            };
            authorize.run();
            requireUnexpired(decision);
            var digest = digest(command);
            Receipt result;
            try {
                result = read(actor,decision,digest,null);
                if (result == null && operation == Operation.RECEIPT) throw new Unavailable();
            } catch (Conflict | Unavailable outcome) {
                // An expired caller must not distinguish an absent receipt from a conflicting key.
                authorize.run();
                throw outcome;
            }
            if (result == null) {
                var id = UUID.randomUUID();
                insert(actor,decision,digest,id);
                result = read(actor,decision,digest,id);
                if (result == null) throw new Unavailable();
            }
            authorize.run();
            // The public Identity proof expires with its callback. Both issuers keep their own guards.
            var owner = Thread.currentThread();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || Thread.currentThread() != owner || !transactions.bound(holder,connection))
                        throw new Unavailable();
                    requireUnexpired(decision);
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private void insert(Assignment actor, Decision d, byte[] digest, UUID id) {
        var previous = jdbc.queryForObject("""
            SELECT coalesce(max(revision),0) FROM finance.cod_control_revision
            WHERE organization_id=? AND obligation_id IS NOT DISTINCT FROM ?
            """, Long.class,d.organization(),d.obligation().orElse(null));
        if (previous == null || previous != d.expectedRevision()) throw new Conflict();
        if (jdbc.update("""
            INSERT INTO finance.cod_control_revision
            (id,organization_id,obligation_id,revision,actor_id,assignment_id,assignment_version,
             evidence_id,evidence_version,policy_version,environment,disputed,held,restricted,
             content_digest,valid_until,original_key,audit_id)
            VALUES (?,?,?,?,?,?,?,?,?,'DEC-19','TEST',?,?,?,?,?,?,?)
            """,id,d.organization(),d.obligation().orElse(null),previous+1,actor.actorId(),actor.assignmentId(),
                actor.version(),d.evidence(),d.evidenceVersion(),d.disputed(),d.held(),d.restricted(),
                digest,Timestamp.from(d.validUntil()),actor.binding().originalKey(),UUID.randomUUID()) != 1)
            throw new Unavailable();
    }

    private Receipt read(Assignment actor, Decision d, byte[] digest, UUID inserted) {
        var rows = jdbc.query("""
            SELECT id,revision,recorded_at,organization_id,obligation_id,evidence_id,evidence_version,
                   disputed,held,restricted,content_digest,valid_until,
                   xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
            FROM finance.cod_control_revision
            WHERE actor_id=? AND original_key=? AND policy_version='DEC-19' AND environment='TEST'
            """, (rs,n) -> {
                UUID id = rs.getObject(1,UUID.class);
                if (inserted == null ? !rs.getBoolean(13) : !inserted.equals(id)) throw new Unavailable();
                if (!d.organization().equals(rs.getObject(4,UUID.class))
                        || !MessageDigest.isEqual(digest,rs.getBytes(11))) throw new Conflict();
                if (!Objects.equals(d.obligation().orElse(null),rs.getObject(5,UUID.class))
                        || !d.evidence().equals(rs.getObject(6,UUID.class)) || d.evidenceVersion()!=rs.getLong(7)
                        || rs.getLong(2)!=d.expectedRevision()+1 || d.disputed()!=rs.getBoolean(8)
                        || d.held()!=rs.getBoolean(9) || d.restricted()!=rs.getBoolean(10)
                        || !d.validUntil().equals(rs.getTimestamp(12).toInstant())) throw new Unavailable();
                return new Receipt(id,rs.getLong(2),rs.getTimestamp(3).toInstant(),d.disputed() || d.held() || d.restricted());
            },actor.actorId(),actor.binding().originalKey());
        if (rows.size()>1) throw new Unavailable();
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private void requireUnexpired(Decision decision) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT clock_timestamp() < ?", Boolean.class,
                Timestamp.from(decision.validUntil())))) throw new Unavailable();
    }

    private void lock(String suffix) {
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?,0))",
                (rs,n) -> 0,"finance.reconciliation/v1/" + suffix);
    }

    private static boolean invalid(UUID id) { return id == null || id.equals(new UUID(0,0)); }

    private static byte[] digest(Command command) {
        // Receipt and confirm must identify exactly the same original request.
        var b = command.binding();
        var body = "COD_CONTROL_RECORD/v1/" + b.scopeId() + "/" + b.caseId() + "/" + b.revision()
                + "/" + command.evidence() + "/" + command.evidenceVersion();
        try {
            return MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.US_ASCII));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
