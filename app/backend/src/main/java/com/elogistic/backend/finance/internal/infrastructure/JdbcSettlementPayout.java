package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementPayout;
import com.elogistic.backend.finance.api.CodSettlementHistory.Stage;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.internal.domain.SettlementPayout;
import com.elogistic.backend.finance.internal.domain.SettlementPayout.Next;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import com.elogistic.backend.finance.internal.domain.SettlementStatement.Entry;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.finance.internal.infrastructure.JdbcSettlementPeriod.requireBound;

/** TEST only. Record one intent or recover its independently verified result. No transfer in this transaction. */
final class JdbcSettlementPayout implements CodSettlementPayout {
    interface Evidence extends SettlementStatement.Results {
        /** Read-only lookup of a committed simulated payout. Empty means unresolved, never permission to pay. */
        Optional<SettlementStatement.Result> original(UUID organization, UUID attempt, UUID key);
    }

    record Request(UUID organization, UUID settlement, UUID approval, long revision, String digest, UUID key) {
        Request {
            new Operation(organization,Action.PAYOUT,key);
            if (!valid(settlement) || !valid(approval) || revision!=2 || digest==null
                    || !digest.matches("[0-9a-f]{64}")) throw stale();
        }
        @Override public String toString() { return "SettlementPayoutRequest[redacted]"; }
    }

    enum Status { AWAITING_RESULT, PAID, FAILED }
    record Receipt(UUID settlement, UUID attempt, long amountVnd, Status status, UUID resultReceipt) {
        @Override public String toString() { return "SettlementPayoutReceipt[redacted]"; }
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final JdbcSettlementApproval.Charges charges;
    private final Evidence evidence;

    JdbcSettlementPayout(DataSource source, String environment, ZoneId zone,
                         JdbcSettlementApproval.Charges charges, Evidence evidence) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.charges=Objects.requireNonNull(charges);
        this.evidence=Objects.requireNonNull(evidence);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public CodSettlementReceipts.Receipt requestApproved(
            CodSettlementAccess access, CodSettlementReceipts.Original command) {
        if (command==null || command.command().action()!=Action.PAYOUT) throw unavailable();
        var result=request(access,new Request(command.command().organization(),command.settlement(),
                command.reference(),command.revision(),command.digest(),command.command().key()));
        return receipt(command,result);
    }

    CodSettlementReceipts.Receipt recoverOriginal(CodSettlementAccess access, CodSettlementReceipts.Original command) {
        if (command==null || command.command().action()!=Action.PAYOUT) throw unavailable();
        return receipt(command,recover(access,new Request(command.command().organization(),command.settlement(),
                command.reference(),command.revision(),command.digest(),command.command().key())));
    }

    private static CodSettlementReceipts.Receipt receipt(CodSettlementReceipts.Original command, Receipt result) {
        var stage=switch (result.status()) {
            case AWAITING_RESULT -> Stage.PAYOUT_REQUESTED;
            case PAID -> Stage.SUCCEEDED;
            case FAILED -> Stage.FAILED;
        };
        return new CodSettlementReceipts.Receipt(command,result.settlement(),result.attempt(),
                result.amountVnd(),stage,result.resultReceipt());
    }

    Receipt request(CodSettlementAccess access, Request request) {
        return process(access,request,false);
    }

    /** Never creates a payout intent. May append only a definitive result to the existing intent. */
    Receipt recover(CodSettlementAccess access, Request request) {
        return process(access,request,true);
    }

    private Receipt process(CodSettlementAccess access, Request request, boolean recovery) {
        if (access==null || request==null || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection=holder.getConnection();
        var owner=Thread.currentThread();
        var operation=new Operation(request.organization(),Action.PAYOUT,request.key());
        requireBound(source,holder,connection,owner);
        var actor=access.requireCurrent(holder,operation);
        if (actor==null || !operation.equals(actor.operation())) throw new SecurityException();
        Runnable guard=() -> {
            requireBound(source,holder,connection,owner);
            if (!actor.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
            requireBound(source,holder,connection,owner);
        };
        requireBound(source,holder,connection,owner);
        JdbcSettlementPeriod.lockOrganization(jdbc,operation);
        guard.run();
        var batch=JdbcSettlementJournal.find(jdbc,zone,request.organization(),null,request.settlement())
                .orElseThrow(JdbcSettlementPayout::unavailable);
        var entries=batch.entries();
        var value=batch.allocations();
        if (entries.size()<2 || !entries.get(1).id().equals(request.approval())
                || !value.sourceDigest().equals(request.digest()) || value.netVnd()<=0) throw stale();
        var prior=jdbc.query("""
                SELECT id FROM finance.cod_settlement_event WHERE actor_id=? AND original_key=? AND revision<4
                """,(rs,n) -> rs.getObject(1,UUID.class),actor.actorId(),request.key());
        if (entries.size()==2 ? !prior.isEmpty() : prior.size()!=1 || !entries.get(2).id().equals(prior.getFirst()))
            throw new CodSettlementPayout.Conflict("SETTLEMENT_KEY_CONFLICT");
        var next=SettlementPayout.fromJournal(holder,access,actor,batch.id(),value,entries,evidence);
        guard.run();
        if (next==Next.REQUEST_ONCE) {
            if (recovery) throw unavailable();
            JdbcSettlementApproval.requireEligible(jdbc,holder,charges,batch,java.util.Optional.of(actor));
            guard.run();
            var intent=new Entry(UUID.randomUUID(),3,"PAYOUT_REQUESTED",request.approval(),
                    actor.actorId(),request.key(),entries.get(1).digest(),null);
            append(holder,batch,actor,intent,guard);
            return new Receipt(batch.id(),intent.id(),value.netVnd(),Status.AWAITING_RESULT,null);
        }
        var attempt=entries.get(2);
        if (next==Next.LOOK_UP_ORIGINAL && recovery) {
            var found=evidence.original(request.organization(),attempt.id(),request.key());
            guard.run();
            if (found.isPresent()) {
                var proof=found.get();
                var result=new Entry(UUID.randomUUID(),4,proof.succeeded() ? "SUCCEEDED" : "FAILED",attempt.id(),
                        actor.actorId(),request.key(),attempt.digest(),proof.receipt());
                var candidate=new ArrayList<>(entries);
                candidate.add(result);
                next=SettlementPayout.fromJournal(holder,access,actor,batch.id(),value,candidate,
                        (org,id,receipt) -> {
                            if (!proof.equals(evidence.lookup(org,id,receipt))) throw unavailable();
                            return proof;
                        });
                guard.run();
                append(holder,batch,actor,result,guard);
                return resolved(batch,attempt,next,proof.receipt());
            }
        }
        if (next==Next.LOOK_UP_ORIGINAL)
            return new Receipt(batch.id(),attempt.id(),value.netVnd(),Status.AWAITING_RESULT,null);
        return resolved(batch,attempt,next,entries.get(3).resultReceipt());
    }

    private static Receipt resolved(JdbcSettlementJournal.Batch batch, Entry attempt, Next next, UUID proof) {
        Status status=switch (next) {
            case KEEP_OUTSTANDING -> Status.FAILED;
            case ALREADY_PAID -> Status.PAID;
            default -> throw unavailable();
        };
        return new Receipt(batch.id(),attempt.id(),batch.allocations().netVnd(),status,proof);
    }

    private void append(ConnectionHolder holder, JdbcSettlementJournal.Batch batch, CodSettlementAccess.Assignment actor,
                        Entry event, Runnable guard) {
        var owner=Thread.currentThread();
        var connection=holder.getConnection();
        try {
            if (jdbc.update("""
                    INSERT INTO finance.cod_settlement_event(id,settlement_id,revision,kind,previous_id,
                        actor_id,assignment_id,assignment_version,original_key,content_digest,result_receipt_id,audit_id)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                    """,event.id(),batch.id(),event.revision(),event.kind(),event.previous(),actor.actorId(),
                    actor.assignmentId(),actor.version(),event.key(),event.digest(),event.resultReceipt(),UUID.randomUUID())!=1)
                throw unavailable();
            guard.run();
            if (event.revision()==3) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) {
                        requireBound(source,holder,connection,owner);
                        JdbcSettlementApproval.requireCurrentControls(jdbc,batch.allocations());
                        JdbcSettlementApproval.requireReservedFreight(jdbc,batch);
                    }
                });
            }
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static boolean valid(UUID id) { return id!=null && !id.equals(new UUID(0,0)); }
    private static IllegalStateException unavailable() { return new IllegalStateException("PAYOUT_SOURCE_UNAVAILABLE"); }
    private static IllegalStateException stale() { return new CodSettlementPayout.Conflict("SETTLEMENT_REVIEW_STALE"); }
}
