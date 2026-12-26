package com.elogistic.backend.merchant.internal.infrastructure;

import com.elogistic.backend.merchant.api.customer.ReturnRecipientMandates;
import java.sql.Connection;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Default-uncomposed TEST provider. A role or a generic outgoing handover grant is insufficient. */
public final class JdbcReturnRecipientMandates implements ReturnRecipientMandates {
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final BooleanSupplier enabled;

    public JdbcReturnRecipientMandates(DataSource source, String environment, BooleanSupplier enabled) {
        if (!"TEST".equals(environment)) throw unavailable();
        this.source=Objects.requireNonNull(source);
        this.enabled=Objects.requireNonNull(enabled);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    @Override public <T> T withCurrent(Access access, Selection selected, Function<View,T> work) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) throw unavailable();
        try {
            var thread=Thread.currentThread();
            var connection=holder.getConnection();
            Runnable bound=()->{
                if (!enabled.getAsBoolean() || Thread.currentThread()!=thread
                        || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()
                        || TransactionSynchronizationManager.getResource(source)!=holder
                        || holder.isRollbackOnly() || holder.getConnection()!=connection) throw unavailable();
                try {
                    if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                        throw unavailable();
                } catch (java.sql.SQLException failure) { throw unavailable(); }
            };
            Runnable admitted=()->{
                bound.run();
                if (!selected.accountId().equals(access.accountId())) throw unavailable();
                access.requireCurrent(holder,selected);bound.run();
            };
            admitted.run();
            jdbc.query("SELECT pg_advisory_xact_lock(730023,1)",(r,n)->0);
            var original=load(selected);
            Runnable current=()->{
                bound.run();
                if (!original.equals(load(selected))) throw unavailable();
                bound.run();
            };
            final class Locked implements View {
                boolean open=true;
                public Mandate requireCurrent(Object resource) {
                    if (!open || resource!=holder) throw unavailable();
                    admitted.run();current.run(); return original;
                }
            }
            var view=new Locked();
            try {
                var result=work.apply(view);
                view.requireCurrent(holder);
                // Identity/Orders retain their own private guards. Never re-enter a
                // public admission callback after it closed at the end of the command.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { current.run(); }
                });
                return result;
            } finally { view.open=false; }
        } catch (RuntimeException | Error failure) { holder.setRollbackOnly(); throw failure; }
    }

    private Mandate load(Selection selected) {
        var rows=jdbc.query("""
                SELECT r.event_id,r.authority_version,r.membership_id,r.valid_until
                FROM merchant.return_recipient_mandate r
                JOIN merchant.membership m ON m.id=r.membership_id AND m.organization_id=r.organization_id
                    AND m.account_id=r.account_id AND m.authority_version=r.authority_version AND m.state='ACTIVE'
                JOIN merchant.organization o ON o.id=m.organization_id AND o.state='ACTIVE' AND o.environment='TEST'
                JOIN merchant.facility f ON f.id=r.facility_id AND f.organization_id=r.organization_id AND f.state='ACTIVE'
                WHERE r.account_id=? AND r.membership_id=? AND r.organization_id=? AND r.facility_id=?
                  AND r.shipment_id=? AND r.action_id=? AND r.action_revision=?
                  AND r.issued_event IS NULL AND r.valid_from<=clock_timestamp() AND r.valid_until>clock_timestamp()
                  AND r.recorded_at<=clock_timestamp()
                  AND r.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND NOT EXISTS (SELECT FROM merchant.return_recipient_mandate newer
                                  WHERE newer.issued_event=r.event_id OR (newer.action_id=r.action_id
                                    AND newer.action_revision=r.action_revision AND newer.event_id<>r.event_id))
                ORDER BY r.event_id
                """,(r,n)->new Mandate(r.getObject(1,UUID.class),r.getLong(2),r.getObject(3,UUID.class),r.getTimestamp(4).toInstant()),
                selected.accountId(),selected.membershipId(),selected.organizationId(),selected.facilityId(),
                selected.shipmentId(),selected.actionId(),selected.actionRevision());
        if (rows.size()!=1) throw unavailable();
        return rows.getFirst();
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_RECIPIENT_UNAVAILABLE"); }
}
