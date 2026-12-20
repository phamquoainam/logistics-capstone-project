package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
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

    public JdbcSettlementHistory(DataSource source, String environment, ZoneId zone, SettlementStatement.Results results) {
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
