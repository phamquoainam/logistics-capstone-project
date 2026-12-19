package com.elogistic.backend.finance.internal.infrastructure;

import com.elogistic.backend.finance.api.FreightAdjustmentAccess;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Action;
import com.elogistic.backend.finance.api.FreightAdjustmentAccess.Binding;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Original Business charge only. UNPAID at Booking establishes neither a balance nor an approval. */
final class JdbcFreightDeductionReview {
    private final DataSource source;
    private final JdbcTemplate jdbc;

    JdbcFreightDeductionReview(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source = Objects.requireNonNull(source);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    record Original(UUID quote, long bookedVnd) {
        Original {
            if (quote == null || quote.equals(new UUID(0, 0)) || bookedVnd <= 0) throw unavailable();
        }
        @Override public String toString() { return "OriginalFreight[redacted]"; }
    }

    Original preview(FreightAdjustmentAccess access, Binding binding) {
        if (access == null || binding == null || binding.action() != Action.PREVIEW) throw new SecurityException();
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        var connection = holder.getConnection();
        var owner = Thread.currentThread();
        JdbcSettlementPeriod.requireBound(source, holder, connection, owner);
        var issued = access.requireCurrent(holder, binding);
        if (issued == null || !binding.equals(issued.binding())) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source, holder, connection, owner);
        JdbcSettlementPeriod.lockOrganization(jdbc, binding.organization(), false);
        if (!issued.equals(access.requireCurrent(holder, binding))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source, holder, connection, owner);
        var original = readOriginal(jdbc,binding);
        if (!issued.equals(access.requireCurrent(holder, binding))) throw new SecurityException();
        JdbcSettlementPeriod.requireBound(source, holder, connection, owner);
        return original;
    }

    /** Caller has already acquired the organization lock and verified the exact document duty. */
    static Original readOriginal(JdbcTemplate jdbc, Binding binding) {
        var rows = jdbc.query("""
                SELECT quote_id, amount_vnd FROM finance.pilot_shipping_obligation
                 WHERE id=? AND shipment_id=? AND organization_id=? AND owner_type='BUSINESS'
                   AND policy_version='BR13-BUSINESS-LOCAL-01' AND currency='VND'
                   AND payer='SENDER' AND method='CASH_ON_HANDOVER' AND state='UNPAID'
                   AND created_at<=clock_timestamp()
                   AND xmin IS DISTINCT FROM CAST(pg_current_xact_id_if_assigned() AS xid)
                """, (rs, n) -> new Original(rs.getObject(1, UUID.class), rs.getLong(2)),
                binding.obligation(), binding.shipment(), binding.organization());
        if (rows.size() != 1) throw unavailable();
        return rows.get(0);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("FREIGHT_ORIGINAL_UNAVAILABLE");
    }
}
