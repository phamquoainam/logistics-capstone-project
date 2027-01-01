package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.ShipmentFreightReads;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@ConditionalOnProperty(name = "shipping.pilot.environment", havingValue = "TEST")
public final class JdbcShipmentFreightReads implements ShipmentFreightReads {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcShipmentFreightReads(DataSource source) {
        this.source = source;
        jdbc = new JdbcTemplate(source);
    }

    @Override public String status(Runnable requireCurrent, UUID shipment) {
        if (requireCurrent == null || shipment == null ||
                !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw new SecurityException();
        var connection = holder.getConnection();
        var thread = Thread.currentThread();
        requireCurrent.run();
        JdbcSettlementPeriod.requireBound(source, holder, connection, thread);
        // V20/V26 preserve UNPAID at booking. Optional TEST journals supersede that snapshot.
        var exclusions = jdbc.queryForObject("""
                SELECT to_regclass('finance.freight_transaction') IS NOT NULL,
                       to_regclass('finance.cod_settlement_deduction') IS NOT NULL,
                       to_regclass('finance.cod_review_evidence') IS NOT NULL
                """, (rs,n) ->
                (rs.getBoolean(1) ? " AND NOT EXISTS (SELECT FROM finance.freight_transaction t WHERE t.obligation_id=o.id)" : "")
              + (rs.getBoolean(2) ? " AND NOT EXISTS (SELECT FROM finance.cod_settlement_deduction d WHERE d.charge_id=o.id)" : "")
              + (rs.getBoolean(3) ? """
                     AND NOT EXISTS (SELECT FROM finance.cod_review_evidence e
                         WHERE (e.organization_id=o.organization_id OR o.owner_type='PERSONAL') AND e.shipment_id=o.shipment_id
                           AND e.kind='BALANCE' AND (e.paid_vnd>0 OR e.deducted_vnd>0))
                    """ : ""));
        var rows = jdbc.queryForList("""
                SELECT o.state FROM finance.pilot_shipping_obligation o
                 WHERE o.shipment_id=? AND o.owner_type IN ('PERSONAL','BUSINESS')
                   AND o.state='UNPAID' AND o.currency='VND' AND o.amount_vnd>0
                """ + exclusions, String.class, shipment);
        requireCurrent.run();
        JdbcSettlementPeriod.requireBound(source, holder, connection, thread);
        return rows.size() == 1 ? rows.getFirst() : null;
    }
}
