package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnHandoverReads.DropOff;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** T14 isolated TEST only. Orders must bind the requester and the consumed Quote through commit. */
public final class JdbcReturnDropOffEvidence {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final String environment;
    private final BooleanSupplier enabled;

    public JdbcReturnDropOffEvidence(DataSource source, String environment, BooleanSupplier enabled) {
        this.source = Objects.requireNonNull(source);
        this.environment = environment;
        this.enabled = Objects.requireNonNull(enabled);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(3);
    }

    public DropOff requireOriginal(Object resource, UUID shipmentId, String bookedDropOffCode) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw unavailable();
        try {
            if (resource != holder || shipmentId == null || bookedDropOffCode == null
                    || !bookedDropOffCode.matches("[A-Z0-9][A-Z0-9-]{0,31}")) throw unavailable();
            Connection connection = holder.getConnection();
            Receipt original = read(holder, connection, shipmentId, bookedDropOffCode);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (readOnly || !original.equals(read(holder, connection, shipmentId, bookedDropOffCode)))
                        throw unavailable();
                }
            });
            return original.origin();
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private record Receipt(UUID id, DropOff origin) {}

    private Receipt read(ConnectionHolder holder, Connection connection, UUID shipment, String code) {
        if (!"TEST".equals(environment) || !enabled.getAsBoolean()
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || TransactionSynchronizationManager.getResource(source) != holder
                || holder.isRollbackOnly() || holder.getConnection() != connection) throw unavailable();
        try {
            if (connection.getAutoCommit() || connection.isReadOnly()
                    || connection.getTransactionIsolation() != Connection.TRANSACTION_READ_COMMITTED) throw unavailable();
        } catch (SQLException failure) {
            throw unavailable();
        }
        // V21 receipt and V45 revision are immutable. A visible INSERT by this transaction
        // (including a savepoint) is not a committed receipt. Only fresh isolated PG18 fixtures.
        var rows = jdbc.query("""
                SELECT i.id, i.site_id, v.version FROM dispatch.pilot_intake_acceptance i
                JOIN dispatch.carrier_site_version v ON (v.id,v.site_id)=(i.site_version_id,i.site_id)
                JOIN dispatch.carrier_site s ON s.id=i.site_id AND s.type='STATION' AND s.code=i.station_code
                WHERE i.shipment_id=? AND i.station_code=? AND i.inspection='MATCHED'
                  AND i.environment='TEST' AND v.environment='TEST'
                  AND i.provenance='SIMULATION' AND v.provenance='SIMULATION'
                  AND pg_catalog.pg_xact_status(i.xmin::text::xid8)='committed'
                """, (rs,n) -> new Receipt(rs.getObject(1, UUID.class),
                        new DropOff(new Revision(rs.getObject(2, UUID.class), rs.getLong(3)))), shipment, code);
        if (rows.size() != 1) throw unavailable();
        return rows.get(0);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("RETURN_DROP_OFF_UNAVAILABLE");
    }
}
