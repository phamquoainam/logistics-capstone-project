package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.MerchantCodStatement;
import com.elogistic.backend.finance.api.MerchantStatementReads;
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

/** Isolated Group C. The authorized Merchant scope owns the transaction and its revocation guards.
 * Never derives a historical allocation from today's holds, charges or preview. No automatic wiring. */
public final class JdbcMerchantStatementReads implements MerchantStatementReads {
    private final DataSource source;
    private final ZoneId zone;
    private final JdbcTemplate jdbc;
    private final SettlementStatement.Results results;

    public JdbcMerchantStatementReads(DataSource source,String environment,ZoneId zone,SettlementStatement.Results results) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.zone=Objects.requireNonNull(zone);
        this.results=Objects.requireNonNull(results);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public Optional<MerchantCodStatement> onDate(Access access, LocalDate date) {
        if (date==null || date.getYear()<1 || date.getYear()>9999) throw unavailable();
        return read(access,date,null);
    }

    @Override public Optional<MerchantCodStatement> detail(Access access,UUID settlement) {
        if (settlement==null || settlement.equals(new UUID(0,0))) throw unavailable();
        return read(access,null,settlement);
    }

    private Optional<MerchantCodStatement> read(Access access,LocalDate day,UUID settlement) {
        if (access==null || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection=holder.getConnection();
        var thread=Thread.currentThread();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        var org=access.requireOrganization();
        if (org==null || org.equals(new UUID(0,0))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        jdbc.query("SELECT pg_catalog.pg_advisory_xact_lock_shared(pg_catalog.hashtextextended(?,0))",
                (rs,n)->0,"finance.reconciliation/v1/org/"+org);
        if (!org.equals(access.requireOrganization())) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        var value=JdbcSettlementJournal.find(jdbc,zone,org,day,settlement)
                .flatMap(batch -> SettlementStatement.fromJournal(batch.id(),batch.allocations(),batch.entries(),results));
        if (!org.equals(access.requireOrganization())) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        return value;
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
