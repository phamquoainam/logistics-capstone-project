package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementApproval;
import com.elogistic.backend.finance.api.CodSettlementHistory.Stage;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.CodSettlementAccess.Action;
import com.elogistic.backend.finance.api.CodSettlementAccess.Operation;
import com.elogistic.backend.finance.internal.domain.SettlementCalculation.*;
import com.elogistic.backend.finance.internal.domain.SettlementStatement.Entry;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.elogistic.backend.finance.internal.infrastructure.JdbcSettlementPeriod.requireBound;

/** Group C, isolated TEST. Approve one committed preparation, never initiate a payout. */
final class JdbcSettlementApproval implements CodSettlementApproval {
    /** Owner must prove the complete current charge set, excluding only this settlement's reservation
     * from prior use. Keep private resource, charge and policy guards through transaction completion. */
    interface Charges {
        Deductions current(Object resource, Period period, UUID reservedBy, Optional<CodSettlementAccess.Assignment> payer);
    }

    record Request(UUID organization, UUID settlement, UUID preparation, long revision, String digest, UUID key) {
        Request {
            new Operation(organization, Action.APPROVE, key);
            if (!valid(settlement) || !valid(preparation) || revision!=1 || digest==null
                    || !digest.matches("[0-9a-f]{64}")) throw stale();
        }
        @Override public String toString() { return "SettlementApprovalRequest[redacted]"; }
    }

    record Receipt(UUID settlement, UUID approval, long revision, long netVnd) {
        @Override public String toString() { return "SettlementApprovalReceipt[redacted]"; }
    }

    private final DataSource source;
    private final ZoneId zone;
    private final Charges charges;
    private final JdbcTemplate jdbc;

    JdbcSettlementApproval(DataSource source, String environment, ZoneId zone, Charges charges) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.charges=Objects.requireNonNull(charges);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public CodSettlementReceipts.Receipt approvePrepared(
            CodSettlementAccess access, CodSettlementReceipts.Original command) {
        if (command==null || command.command().action()!=Action.APPROVE) throw unavailable();
        var approved=approve(access,new Request(command.command().organization(),command.settlement(),
                command.reference(),command.revision(),command.digest(),command.command().key()));
        return new CodSettlementReceipts.Receipt(command,approved.settlement(),approved.approval(),
                approved.netVnd(),Stage.APPROVED,null);
    }

    Receipt approve(CodSettlementAccess access, Request request) {
        if (access==null || request==null || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection=holder.getConnection();
        var owner=Thread.currentThread();
        var operation=new Operation(request.organization(),Action.APPROVE,request.key());
        requireBound(source,holder,connection,owner);
        var actor=access.requireCurrent(holder,operation);
        if (actor==null || !operation.equals(actor.operation())) throw new SecurityException();
        requireBound(source,holder,connection,owner);
        JdbcSettlementPeriod.lockOrganization(jdbc,operation);
        if (!actor.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
        requireBound(source,holder,connection,owner);

        var batch=JdbcSettlementJournal.find(jdbc,zone,request.organization(),null,request.settlement())
                .orElseThrow(JdbcSettlementApproval::unavailable);
        var value=batch.allocations();
        var entries=batch.entries();
        if (entries.isEmpty()) throw unavailable();
        var first=entries.getFirst();
        if (first.revision()!=1 || !"PREPARED".equals(first.kind()) || first.previous()!=null
                || !matches(first,value) || value.netVnd()<0) throw unavailable();

        var original=jdbc.query("""
                SELECT id FROM finance.cod_settlement_event
                 WHERE actor_id=? AND original_key=? AND revision<4
                """,(rs,n) -> rs.getObject(1,UUID.class),actor.actorId(),request.key());
        boolean same=first.id().equals(request.preparation()) && value.sourceDigest().equals(request.digest());
        if (!original.isEmpty()) {
            if (original.size()!=1 || !same || entries.size()<2) throw conflict();
            var prior=entries.get(1);
            if (prior.revision()!=2 || !"APPROVED".equals(prior.kind()) || !matches(prior,value)
                    || !first.id().equals(prior.previous()) || !prior.id().equals(original.getFirst())
                    || !actor.actorId().equals(prior.actor()) || !request.key().equals(prior.key())) throw conflict();
            if (!actor.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
            requireBound(source,holder,connection,owner);
            return new Receipt(batch.id(),prior.id(),prior.revision(),value.netVnd());
        }
        if (!same || entries.size()!=1) throw stale();
        requireEligible(jdbc,holder,charges,batch,Optional.empty());
        requireBound(source,holder,connection,owner);
        if (!actor.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
        requireBound(source,holder,connection,owner);
        var approval=UUID.randomUUID();
        try {
            if (jdbc.update("""
                    INSERT INTO finance.cod_settlement_event(id,settlement_id,revision,kind,previous_id,
                        actor_id,assignment_id,assignment_version,original_key,content_digest,audit_id)
                    VALUES(?,?,2,'APPROVED',?,?,?,?,?,?,?)
                    """,approval,batch.id(),first.id(),actor.actorId(),actor.assignmentId(),actor.version(),
                    request.key(),first.digest(),UUID.randomUUID())!=1) throw unavailable();
            if (!actor.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
            requireBound(source,holder,connection,owner);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    requireBound(source,holder,connection,owner);
                    requireCurrentControls(jdbc,value);
                    requireReservedFreight(jdbc,batch);
                }
            });
            return new Receipt(batch.id(),approval,2,value.netVnd());
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    static void requireEligible(JdbcTemplate jdbc, ConnectionHolder holder, Charges charges, JdbcSettlementJournal.Batch batch,
                                Optional<CodSettlementAccess.Assignment> payer) {
        var value=batch.allocations();
        requireCurrentControls(jdbc,value);
        var current=charges.current(holder,value.period(),batch.id(),payer);
        if (current==null) throw unavailable();
        if (!current.organization().equals(value.period().organization()) || !current.period().equals(value.period().id())
                || current.entries().size()!=value.deductions().size()
                || !Set.copyOf(value.deductions()).equals(Set.copyOf(current.entries()))) throw stale();
        requireReservedFreight(jdbc,batch);
    }

    static void requireReservedFreight(JdbcTemplate jdbc, JdbcSettlementJournal.Batch batch) {
        JdbcSettlementJournal.requireFreight(jdbc,batch.allocations(),batch.id());
    }

    static void requireCurrentControls(JdbcTemplate jdbc,Preview value) {
        var period=value.period();
        var latest=JdbcSettlementPeriod.controls(jdbc,period.organization(),period.id(),period.matched().size());
        if (!period.merchant().equals(latest.get(Optional.empty()))) throw stale();
        for (var item:value.reviewedItems()) {
            if (!item.current().equals(latest.get(Optional.of(item.obligation())))) throw stale();
        }
    }

    private static boolean matches(Entry event,Preview value) {
        return value.sourceDigest().equals(HexFormat.of().formatHex(event.digest()));
    }
    private static boolean valid(UUID id) { return id!=null && !id.equals(new UUID(0,0)); }
    private static IllegalStateException unavailable() { return new IllegalStateException("SETTLEMENT_SOURCE_UNAVAILABLE"); }
    private static IllegalStateException stale() { return new CodSettlementApproval.Conflict("SETTLEMENT_REVIEW_STALE"); }
    private static IllegalStateException conflict() { return new CodSettlementApproval.Conflict("SETTLEMENT_KEY_CONFLICT"); }
}
