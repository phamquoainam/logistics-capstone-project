package com.elogistic.backend.merchant.internal.infrastructure;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Optional C TEST predicate. Identity and Orders must independently retain the
 * verified recipient, current approval and original Booking through commit.
 * A successful read is neither a physical receipt nor a transferable permit. */
public final class JdbcReturnRecipientMandates {
    public record Scope(UUID account, UUID membership, UUID organization, UUID facility,
                        UUID shipment, UUID action, long revision) {
        public Scope {
            for (UUID id : java.util.List.of(account,membership,organization,facility,shipment,action))
                if (id.equals(new UUID(0,0))) throw denied();
            if (revision!=2) throw denied();
        }
        @Override public String toString() { return "ReturnRecipientScope[redacted]"; }
    }

    private final DataSource source;
    private final JdbcTemplate jdbc;

    public JdbcReturnRecipientMandates(DataSource source, String environment) {
        if (!"TEST".equals(environment)) throw denied();
        this.source=Objects.requireNonNull(source);
        jdbc=new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    public void requireCurrent(Object resource, Scope expected) {
        if (!(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder))
            throw denied();
        try {
            if (resource!=holder) throw denied();
            checkMandate(holder,expected);
        } catch (RuntimeException | Error failure) {
            // A consumer may map denial to an unavailable result. Never commit the
            // attempted handover in that case or mark a supplied foreign holder.
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private void checkMandate(ConnectionHolder holder, Scope expected) {
        Thread thread=Thread.currentThread();
        Connection connection=holder.getConnection();
        Runnable bound=()->{
            if (Thread.currentThread()!=thread || TransactionSynchronizationManager.getResource(source)!=holder
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || holder.isRollbackOnly() || holder.getConnection()!=connection) throw denied();
            try {
                if (connection.getAutoCommit() || connection.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
                    throw denied();
            } catch (SQLException ex) { throw denied(); }
        };
        bound.run();
        // Same lock and separate post-lock statement as BusinessWorkspaces and the fixture owner.
        jdbc.query("SELECT pg_advisory_xact_lock(730023,1)",(r,n)->0);
        UUID original=lookup(expected);
        bound.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                bound.run();
                if (!original.equals(lookup(expected))) throw denied();
            }
        });
    }

    private UUID lookup(Scope s) {
        var rows=jdbc.query("""
                SELECT g.event_id FROM merchant.return_recipient_mandate g
                JOIN merchant.membership m ON (m.id,m.organization_id,m.account_id,m.authority_version)
                    =(g.membership_id,g.organization_id,g.account_id,g.authority_version)
                JOIN merchant.organization o ON o.id=m.organization_id
                JOIN merchant.facility f ON (f.id,f.organization_id)=(g.facility_id,o.id)
                WHERE current_database() ~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
                  AND o.environment='TEST' AND o.state='ACTIVE' AND f.state='ACTIVE' AND m.state='ACTIVE'
                  AND g.account_id=? AND g.membership_id=? AND g.organization_id=? AND g.facility_id=?
                  AND g.shipment_id=? AND g.action_id=? AND g.action_revision=?
                  AND g.issued_event IS NULL AND g.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND g.valid_from<=clock_timestamp() AND clock_timestamp()<g.valid_until
                  AND NOT EXISTS (SELECT FROM merchant.return_recipient_mandate r
                      WHERE r.issued_event=g.event_id OR (r.action_id=g.action_id
                        AND r.action_revision=g.action_revision AND r.event_id<>g.event_id))
                """,(r,n)->r.getObject(1,UUID.class),s.account(),s.membership(),s.organization(),
                s.facility(),s.shipment(),s.action(),s.revision());
        if (rows.size()!=1) throw denied();
        return rows.getFirst();
    }

    private static SecurityException denied() { return new SecurityException("RETURN_RECIPIENT_REQUIRED"); }
}
