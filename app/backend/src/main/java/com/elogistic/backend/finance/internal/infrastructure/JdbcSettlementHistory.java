package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.FinanceChargeReads.Balance;
import com.elogistic.backend.finance.api.FinanceChargeReads.Charge;
import com.elogistic.backend.finance.api.SettlementFreight;
import com.elogistic.backend.finance.api.CodSettlementHistory;
import com.elogistic.backend.finance.api.CodSettlementReceipts;
import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.internal.domain.SettlementStatement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** TEST only. Read the committed chain under Finance admission. Never calls payout recovery. */
public final class JdbcSettlementHistory implements CodSettlementHistory, CodSettlementReceipts {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    private final SettlementStatement.Results results;
    private final boolean unified;

    public JdbcSettlementHistory(DataSource source, String environment, ZoneId zone, SettlementStatement.Results results) {
        this(source,environment,zone,results,false);
    }

    JdbcSettlementHistory(DataSource source,String environment,ZoneId zone,SettlementStatement.Results results,boolean unified) {
        this.unified=unified;
        if (!"TEST".equals(environment)) throw new IllegalStateException("SETTLEMENT_HISTORY_DISABLED");
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.results=Objects.requireNonNull(results);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Optional<History> onDate(CodSettlementAccess access, UUID organization, LocalDate day) {
        if (day==null || day.getYear()<1 || day.getYear()>9999)
            throw new IllegalStateException("SETTLEMENT_HISTORY_UNAVAILABLE");
        return read(access,organization,actor -> JdbcSettlementJournal.find(jdbc,zone,organization,day,null)
                .map(batch -> project(batch, results)));
    }

    @Override public Optional<Receipt> lookup(CodSettlementAccess access, Original original) {
        var operation=original.command();
        var org=operation.organization();
        return read(access,org,actor -> {
            var ids=jdbc.query("""
                    SELECT e.settlement_id FROM finance.cod_settlement_event e
                      JOIN finance.cod_settlement s USING(settlement_id)
                     WHERE s.organization_id=? AND e.actor_id=? AND e.original_key=? AND e.revision<4
                    """,(rs,n) -> rs.getObject(1,UUID.class),org,actor,operation.key());
            if (ids.isEmpty()) return Optional.empty();
            if (ids.size()!=1) throw new IllegalStateException("SETTLEMENT_HISTORY_UNAVAILABLE");
            var batch=JdbcSettlementJournal.find(jdbc,zone,org,null,ids.getFirst()).orElseThrow();
            var entries=batch.entries();
            var value=batch.allocations();
            SettlementStatement.fromJournal(batch.id(),value,entries,results);
            int index=Math.toIntExact(original.revision());
            if (entries.size()<=index || !value.sourceDigest().equals(original.digest())) throw new Conflict();
            var event=entries.get(index);
            if (!actor.equals(event.actor()) || !operation.key().equals(event.key())) throw new Conflict();
            if (index==0) {
                if (!value.period().id().equals(original.reference())
                        || !value.period().businessDate().equals(original.businessDate())) throw new Conflict();
            } else if (!batch.id().equals(original.settlement()) || !original.reference().equals(event.previous()))
                throw new Conflict();
            var status=index==2 ? entries.getLast() : event;
            return Optional.of(new Receipt(original,batch.id(),event.id(),value.netVnd(),
                    Stage.valueOf(status.kind()),status.resultReceipt()));
        });
    }

    private <T> T read(CodSettlementAccess access, UUID organization, java.util.function.Function<UUID,T> work) {
        if (access==null || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw new IllegalStateException("SETTLEMENT_HISTORY_UNAVAILABLE");
        var connection=holder.getConnection();
        var owner=Thread.currentThread();
        var read=new CodSettlementAccess.Operation(organization,CodSettlementAccess.Action.READ,null);
        JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        var duty=access.requireCurrent(holder,read);
        if (duty==null || !read.equals(duty.operation())) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        JdbcSettlementPeriod.lockOrganization(jdbc,read);
        if (!duty.equals(access.requireCurrent(holder,read))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        var history=work.apply(duty.actorId());
        if (!duty.equals(access.requireCurrent(holder,read))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        return history;
    }

    /** The caller has re-admitted this exact Finance row. Never expose COD rows or a payout identifier. */
    Optional<Balance> freightBalance(DataSource owner, Charge charge) {
        if (source != owner || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw new IllegalStateException("FREIGHT_BALANCE_UNAVAILABLE");
        var connection = holder.getConnection();
        JdbcSettlementPeriod.requireBound(source, holder, connection, Thread.currentThread());
        UUID beneficiary = charge.organizationId();
        if (beneficiary==null) {
            if (!unified) return Optional.empty();
            var scopes=jdbc.queryForList("""
                SELECT b.id FROM finance.cod_beneficiary b JOIN finance.pilot_shipping_obligation f ON f.owner_id=b.account_id
                  JOIN finance.cod_obligation o ON o.organization_id=b.id AND o.shipment_id=f.shipment_id AND o.quote_id=f.quote_id
                 WHERE f.id=? AND f.shipment_id=? AND f.owner_type='PERSONAL' AND f.organization_id IS NULL
                   AND b.kind='PERSONAL' AND o.policy_version='PERSONAL_COD_CASH_V1' AND o.environment='TEST'
                """, UUID.class,charge.id(),charge.shipmentId());
            if (scopes.isEmpty()) return Optional.empty();
            if (scopes.size()!=1) throw new IllegalStateException("FREIGHT_HISTORY_INVALID");
            beneficiary=scopes.getFirst();
        }
        JdbcSettlementPeriod.lockOrganization(jdbc, new CodSettlementAccess.Operation(beneficiary,
                CodSettlementAccess.Action.READ, null));
        var rows = jdbc.query("""
            SELECT a.receipt_id, a.revision, a.paid_vnd, a.deducted_vnd, a.amount_vnd, d.settlement_id
              FROM finance.freight_transaction a
              LEFT JOIN finance.cod_settlement_deduction d ON d.evidence_id=a.receipt_id
             WHERE a.obligation_id=? AND a.policy='DEC-19' AND a.organization_id=? AND a.shipment_id=?
               AND a.charge_vnd=? AND a.source_receipt_ref IS NOT NULL
               AND a.recorded_at BETWEEN ? AND clock_timestamp()
               AND a.xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
             ORDER BY a.revision
            """, (rs,n) -> new Approval(rs.getObject(1,UUID.class),rs.getLong(2),rs.getLong(3),
                    rs.getLong(4),rs.getLong(5),rs.getObject(6,UUID.class)),
            charge.id(),beneficiary,charge.shipmentId(),charge.amountVnd(),java.sql.Timestamp.from(charge.createdAt()));
        if (rows.isEmpty()) return Optional.empty();
        long paid=0, deducted=0, reserved=0, version=0;
        for (var row : rows) {
            if (row.revision()!=++version || row.prior()!=deducted || reserved!=0 || row.paid()<paid
                    || row.amount()<=0 || row.amount()>charge.amountVnd()-row.paid()-deducted)
                throw new IllegalStateException("FREIGHT_HISTORY_INVALID");
            paid=row.paid();
            if (row.settlement()==null) {
                if (version!=rows.size()) throw new IllegalStateException("FREIGHT_HISTORY_INVALID");
                break;
            }
            var batch=JdbcSettlementJournal.find(jdbc,zone,beneficiary,null,row.settlement())
                    .orElseThrow(() -> new IllegalStateException("FREIGHT_HISTORY_INVALID"));
            var history=project(batch,results);
            if (!history.deductions().contains(new Deduction(charge.id(),row.evidence(),row.revision(),row.amount())))
                throw new IllegalStateException("FREIGHT_HISTORY_INVALID");
            if (SettlementFreight.history(history).deductedVnd()>0) deducted+=row.amount();
            else reserved=row.amount();
        }
        JdbcSettlementPeriod.requireBound(source, holder, connection, Thread.currentThread());
        return Optional.of(new Balance(paid,deducted,reserved,0,charge.amountVnd()-paid-deducted));
    }

    private record Approval(UUID evidence,long revision,long paid,long prior,long amount,UUID settlement) {
        @Override public String toString() { return "FreightApproval[redacted]"; }
    }

    static History project(JdbcSettlementJournal.Batch batch, SettlementStatement.Results results) {
        var value=batch.allocations();
        // This verifies the chain, separation of duties and independent final result.
        // A single PREPARED row is visible to Finance even before Merchant publication.
        SettlementStatement.fromJournal(batch.id(),value,batch.entries(),results);
        var events=batch.entries().stream().map(entry -> new Event(entry.id(),Stage.valueOf(entry.kind()),
                batch.recordedAt().get(Math.toIntExact(entry.revision()-1)),entry.resultReceipt())).toList();
        return new History(value.period().organization(),value.period().id(),batch.id(),value.period().businessDate(),
                value.items().stream().map(row -> new MerchantCodStatement.Shipment(row.shipment(),row.vnd())).toList(),
                value.deductions().stream().map(row -> new Deduction(row.charge(),row.evidence(),row.version(),row.approvedVnd())).toList(),
                value.grossVnd(),value.deductionsVnd(),value.netVnd(),events,batch.storedDigest());
    }
}
