package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.CodSettlementAccess;
import com.elogistic.backend.finance.api.CodSettlementHistory;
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
public final class JdbcSettlementHistory implements CodSettlementHistory {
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
        if (day==null || day.getYear()<1 || day.getYear()>9999 || access==null
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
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
        var history=JdbcSettlementJournal.find(jdbc,zone,organization,day,null).map(this::project);
        if (!duty.equals(access.requireCurrent(holder,read))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,owner);
        return history;
    }

    private History project(JdbcSettlementJournal.Batch batch) {
        var value=batch.allocations();
        // This verifies the chain, separation of duties and independent final result.
        // A single PREPARED row is visible to Finance even before Merchant publication.
        SettlementStatement.fromJournal(batch.id(),value,batch.entries(),results);
        var events=batch.entries().stream().map(entry -> new Event(entry.id(),Stage.valueOf(entry.kind()),
                batch.recordedAt().get(Math.toIntExact(entry.revision()-1)),entry.resultReceipt())).toList();
        return new History(value.period().organization(),value.period().id(),batch.id(),value.period().businessDate(),
                value.items().stream().map(row -> new MerchantCodStatement.Shipment(row.shipment(),row.vnd())).toList(),
                value.deductions().stream().map(row -> new Deduction(row.charge(),row.evidence(),row.version(),row.approvedVnd())).toList(),
                value.grossVnd(),value.deductionsVnd(),value.netVnd(),events);
    }
}
