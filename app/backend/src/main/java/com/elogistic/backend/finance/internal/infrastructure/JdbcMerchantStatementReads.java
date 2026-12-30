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

    @Override public Optional<Progress> shipment(Access access, UUID shipment) {
        if (shipment == null || shipment.equals(new UUID(0,0))) throw unavailable();
        return authorized(access, org -> {
            var rows = jdbc.query("""
                    SELECT o.amount_vnd, c.id IS NOT NULL collected,
                           EXISTS (SELECT 1 FROM finance.cod_remittance_item i
                              JOIN finance.cod_remittance_request r ON r.id=i.request_id
                              JOIN finance.cod_count_receipt t ON t.request_id=i.request_id
                              JOIN finance.cod_count_item k ON k.request_id=i.request_id AND k.collection_id=i.collection_id
                             WHERE i.collection_id=c.id AND r.courier_id=c.courier_id
                               AND t.environment=o.environment AND r.environment=o.environment
                               AND i.due_vnd=o.amount_vnd AND i.declared_vnd=i.due_vnd
                               AND ((k.discrepancy_id IS NULL AND k.counted_vnd=i.due_vnd AND k.accepted_vnd=i.due_vnd)
                                 OR EXISTS (
                                    SELECT FROM finance.cod_discrepancy_revision d
                                    JOIN finance.cod_discrepancy_correction b ON b.id=d.correcting_receipt_id
                                     WHERE d.obligation_id=o.id AND d.source_ref=k.discrepancy_id AND d.decision='RESOLVED'
                                       AND b.case_id=d.case_id AND b.organization_id=o.organization_id
                                       AND b.request_id=i.request_id AND b.collection_id=c.id
                                       AND ((b.action='ACCEPT_SHORTAGE' AND b.amount_vnd=k.outstanding_vnd
                                             AND k.accepted_vnd+b.amount_vnd=i.due_vnd)
                                         OR (b.action='ACK_EXCESS' AND b.amount_vnd=k.excess_vnd AND k.accepted_vnd=i.due_vnd))
                                 ))) remitted,
                           last_line.outcome, last_line.exclusion_reason, s.settlement_id
                      FROM finance.cod_obligation o
                      LEFT JOIN finance.cod_collection c ON c.obligation_id=o.id
                        AND c.environment=o.environment AND c.cash_confirmed AND c.received_vnd=o.amount_vnd
                      LEFT JOIN LATERAL (
                          SELECT l.outcome,l.exclusion_reason
                            FROM finance.cod_reconciliation_line l
                            JOIN finance.cod_reconciliation_period p ON p.id=l.period_id
                           WHERE l.obligation_id=o.id AND l.shipment_id=o.shipment_id
                             AND p.organization_id=o.organization_id
                           ORDER BY p.business_date DESC LIMIT 1
                      ) last_line ON true
                      LEFT JOIN finance.cod_settlement_item s ON s.obligation_id=o.id
                        AND s.shipment_id=o.shipment_id AND s.included
                     WHERE o.organization_id=? AND o.shipment_id=? AND o.environment='TEST'
                    """, (rs,n) -> {
                var status = "MATCHED".equals(rs.getString("outcome")) ? Reconciliation.MATCHED
                        : "FINANCIAL_HOLD".equals(rs.getString("exclusion_reason")) ? Reconciliation.HOLD : null;
                var id = rs.getObject("settlement_id", UUID.class);
                long amount = rs.getLong("amount_vnd");
                boolean collected = rs.getBoolean("collected");
                boolean remitted = rs.getBoolean("remitted");
                if ((!remitted && status == Reconciliation.MATCHED) || (id != null && status != Reconciliation.MATCHED))
                    throw unavailable();
                // PREPARED is not an approved statement and does not disclose a settlement reference.
                var document = id == null ? null : statement(org, null, id).orElse(null);
                if (document != null && (!org.equals(document.organization()) || !id.equals(document.settlement())
                        || !document.shipments().contains(new MerchantCodStatement.Shipment(shipment, amount)))) throw unavailable();
                return new Progress(org, shipment, Long.toString(amount), collected, remitted, status,
                        document == null ? null : id, document == null ? null : document.businessDate(),
                        document == null ? null : document.payment());
            },org,shipment);
            if (rows.size() > 1) throw unavailable();
            return rows.stream().findFirst();
        });
    }

    private Optional<MerchantCodStatement> statement(UUID org,LocalDate day,UUID settlement) {
        return JdbcSettlementJournal.find(jdbc,zone,org,day,settlement)
                .flatMap(batch -> SettlementStatement.fromJournal(batch.id(),batch.allocations(),batch.entries(),results));
    }

    private Optional<MerchantCodStatement> read(Access access,LocalDate day,UUID settlement) {
        return authorized(access, org -> statement(org,day,settlement));
    }

    private <T> T authorized(Access access, java.util.function.Function<UUID,T> work) {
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
        var value=work.apply(org);
        if (!org.equals(access.requireOrganization())) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source,holder,connection,thread);
        return value;
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATEMENT_UNAVAILABLE"); }
}
