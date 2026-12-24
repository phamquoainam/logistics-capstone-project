package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.CustomerReturnRequests;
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

/** Frozen genuine Intake origin only. Orders retains Customer ownership and the booked code. */
public final class JdbcReturnDropOffOrigins implements CustomerReturnRequests.DropOffOrigin {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcReturnDropOffOrigins(DataSource source, BooleanSupplier enabled) {
        this.source=Objects.requireNonNull(source);this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
    }

    @Override public DropOff requireOriginal(Object resource, UUID shipment, String bookedCode) {
        if(!(resource instanceof ConnectionHolder holder)||shipment==null||shipment.equals(new UUID(0,0))
                ||bookedCode==null||bookedCode.isBlank())throw unavailable();
        var thread=Thread.currentThread();var connection=holder.getConnection();
        Runnable current=()->{
            if(!enabled.getAsBoolean()||Thread.currentThread()!=thread||TransactionSynchronizationManager.getResource(source)!=holder
                    ||holder.getConnection()!=connection||holder.isRollbackOnly()
                    ||!TransactionSynchronizationManager.isActualTransactionActive()
                    ||!TransactionSynchronizationManager.isSynchronizationActive()
                    ||TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw unavailable();
            try {
                if(connection.getAutoCommit()||connection.isReadOnly()
                        ||connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)throw unavailable();
            }catch(SQLException failure){throw unavailable();}
        };
        try {
            // Intake/Network writers use this guard; row locks would require unapproved UPDATE authority.
            current.run();jdbc.execute("SELECT pg_advisory_xact_lock_shared(730021,1)");
            var captured=read(shipment,bookedCode);current.run();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    current.run();if(readOnly||!captured.equals(read(shipment,bookedCode)))throw unavailable();
                }
            });
            return captured;
        }catch(RuntimeException|Error failure){holder.setRollbackOnly();throw failure;}
    }

    private DropOff read(UUID shipment,String code) {
        var rows=jdbc.query("""
                SELECT a.site_id,v.version FROM dispatch.pilot_intake_acceptance a
                JOIN dispatch.carrier_site s ON s.id=a.site_id AND s.code=a.station_code AND s.type='STATION'
                JOIN dispatch.carrier_site_version v ON v.id=a.site_version_id AND v.site_id=s.id
                WHERE a.shipment_id=? AND a.station_code=? AND a.environment='TEST' AND v.environment='TEST'
                  AND a.inspection='MATCHED' AND a.expected_version=0 AND a.provenance='SIMULATION'
                  AND v.state='ACTIVE' AND v.capabilities@>ARRAY['STATION_INTAKE']::text[]
                  AND v.effective_from<=a.occurred_at AND (v.effective_to IS NULL OR a.occurred_at<v.effective_to)
                  AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND a.parcel_count=(SELECT count(*) FROM dispatch.pilot_custody c
                    WHERE c.acceptance_id=a.id AND c.shipment_id=a.shipment_id AND c.station_code=a.station_code)
                  AND EXISTS(SELECT FROM dispatch.pilot_intake_receipt r WHERE r.target_id=a.id
                    AND r.operation='ACCEPT' AND r.shipment_id=a.shipment_id AND r.actor_id=a.actor_id
                    AND r.station_code=a.station_code AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)
                  AND EXISTS(SELECT FROM dispatch.pilot_intake_audit r WHERE r.target_id=a.id
                    AND r.operation='ACCEPT' AND r.shipment_id=a.shipment_id AND r.actor_id=a.actor_id
                    AND r.station_code=a.station_code)
                """,(r,n)->new DropOff(new Revision(r.getObject(1,UUID.class),r.getLong(2))),shipment,code);
        if(rows.size()!=1)throw unavailable();return rows.getFirst();
    }

    private static IllegalStateException unavailable(){return new IllegalStateException("RETURN_ORIGIN_UNAVAILABLE");}
}
