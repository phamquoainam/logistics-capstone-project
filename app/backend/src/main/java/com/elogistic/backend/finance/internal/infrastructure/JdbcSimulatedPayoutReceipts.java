package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementReceipts.Original;
import com.elogistic.backend.finance.internal.domain.SettlementPayout;
import com.elogistic.backend.finance.internal.domain.SettlementStatement.Result;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.elogistic.backend.finance.internal.infrastructure.JdbcSettlementPeriod.requireBound;

/** Isolated TEST only. The immutable posting is the simulated credit. No external payment channel.
 * Intent, simulated posting and journal recovery each require a separate admitted transaction.
 * The driver chooses the simulator mode, never an HTTP input. */
final class JdbcSimulatedPayoutReceipts implements JdbcSettlementPayout.Evidence {
    enum Mode { CREDIT, DECLINE }
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final BooleanSupplier enabled;
    private final Mode mode;
    private final JdbcSettlementApproval.Charges charges;

    JdbcSimulatedPayoutReceipts(DataSource source, String environment, ZoneId zone,
                                BooleanSupplier enabled, Mode mode, JdbcSettlementApproval.Charges charges) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.enabled=Objects.requireNonNull(enabled);
        this.mode=Objects.requireNonNull(mode);
        this.charges=Objects.requireNonNull(charges);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    /** Only for the initial dispatch of an already committed intent. Recovery uses original(), never post(). */
    Result post(CodSettlementAccess access, Original original, UUID attempt) {
        var holder=resource();
        try {
            if (original.command().action()!=CodSettlementAccess.Action.PAYOUT || attempt==null
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) throw unavailable();
            var operation=original.command();
            var thread=Thread.currentThread();
            var connection=holder.getConnection();
            var who=access.requireCurrent(holder,operation);
            Runnable bound=()->{
                requireBound(source,holder,connection,thread);
                if (resource()!=holder) throw unavailable();
            };
            Runnable check=()->{
                bound.run();
                if (who==null || !operation.equals(who.operation())
                        || !who.equals(access.requireCurrent(holder,operation))) throw new SecurityException();
                bound.run();
            };
            check.run();
            JdbcSettlementPeriod.lockOrganization(jdbc,operation);
            check.run();
            var batch=JdbcSettlementJournal.find(jdbc,zone,operation.organization(),null,original.settlement())
                    .orElseThrow(JdbcSimulatedPayoutReceipts::unavailable);
            var entries=batch.entries();
            var value=batch.allocations();
            if (entries.size()<3 || !entries.get(1).id().equals(original.reference())
                    || !entries.get(2).id().equals(attempt) || !value.sourceDigest().equals(original.digest()))
                throw unavailable();
            var next=SettlementPayout.fromJournal(holder,access,who,batch.id(),value,entries,this);
            check.run();
            var prior=original(operation.organization(),attempt,operation.key());
            if (prior.isPresent()) {
                var result=prior.get();
                if (!batch.id().equals(result.settlement()) || result.amountVnd()!=value.netVnd()) throw unavailable();
                check.run();
                return result;
            }
            if (next!=SettlementPayout.Next.LOOK_UP_ORIGINAL || entries.size()!=3) throw unavailable();
            JdbcSettlementApproval.requireEligible(jdbc,holder,charges,batch,java.util.Optional.of(who));
            check.run();
            var id=UUID.randomUUID();
            var outcome=mode==Mode.CREDIT ? "SUCCEEDED" : "FAILED";
            if (jdbc.update("""
                    INSERT INTO finance.cod_simulated_payout_receipt
                        (id,organization_id,settlement_id,attempt_id,original_key,actor_id,
                         assignment_id,assignment_version,amount_vnd,outcome,audit_id)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?)
                    """,id,operation.organization(),batch.id(),attempt,operation.key(),who.actorId(),
                    who.assignmentId(),who.version(),value.netVnd(),outcome,UUID.randomUUID())!=1) throw unavailable();
            check.run();
            // The issuer owns private authorization checks through commit. Do not retain its public callback.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly) throw unavailable();
                    bound.run();
                    JdbcSettlementApproval.requireCurrentControls(jdbc,value);
                    JdbcSettlementApproval.requireReservedFreight(jdbc,batch);
                    bound.run();
                }
            });
            return new Result(operation.organization(),batch.id(),attempt,operation.key(),id,
                    value.netVnd(),mode==Mode.CREDIT);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    @Override public Optional<Result> original(UUID organization, UUID attempt, UUID key) {
        if (key==null) throw unavailable();
        return find(organization,attempt,key,null);
    }

    @Override public Result lookup(UUID organization, UUID attempt, UUID receipt) {
        if (receipt==null) throw unavailable();
        return find(organization,attempt,null,receipt).orElseThrow(JdbcSimulatedPayoutReceipts::unavailable);
    }

    private Optional<Result> find(UUID organization, UUID attempt, UUID key, UUID receipt) {
        var holder=resource();
        if (organization==null || attempt==null) throw unavailable();
        var rows=jdbc.query("""
                SELECT r.organization_id,r.settlement_id,r.attempt_id,r.original_key,r.id,r.amount_vnd,r.outcome,
                       pg_catalog.pg_xact_status(r.xmin::text::xid8)='committed' AS committed
                FROM finance.cod_simulated_payout_receipt r WHERE r.attempt_id=?
                """,(rs,n)->{
            if (!rs.getBoolean("committed") || !organization.equals(rs.getObject(1,UUID.class))
                    || key!=null && !key.equals(rs.getObject(4,UUID.class))
                    || receipt!=null && !receipt.equals(rs.getObject(5,UUID.class))) throw unavailable();
            var succeeded=switch (rs.getString(7)) {
                case "SUCCEEDED" -> true;
                case "FAILED" -> false;
                default -> throw unavailable();
            };
            return new Result(organization,rs.getObject(2,UUID.class),attempt,rs.getObject(4,UUID.class),
                    rs.getObject(5,UUID.class),rs.getLong(6),succeeded);
        },attempt);
        if (rows.size()>1 || resource()!=holder) throw unavailable();
        return rows.stream().findFirst();
    }

    private ConnectionHolder resource() {
        if (!enabled.getAsBoolean()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        requireBound(source,holder,holder.getConnection(),Thread.currentThread());
        return holder;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("SIMULATED_PAYOUT_UNAVAILABLE");
    }
}
