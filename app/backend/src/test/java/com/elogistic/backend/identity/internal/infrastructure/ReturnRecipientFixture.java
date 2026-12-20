package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.merchant.internal.infrastructure.JdbcReturnRecipientMandates.Scope;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** Explicit owner-only TEST input. The caller chooses the verified recipient
 * independently and owns commit/rollback. Never invoked by Booking or approval. */
public final class ReturnRecipientFixture {
    private ReturnRecipientFixture() {}

    private static void lock(Connection owner) throws SQLException {
        if (owner.getAutoCommit() || owner.getTransactionIsolation()!=Connection.TRANSACTION_READ_COMMITTED)
            throw denied();
        try (var s=owner.createStatement()) {
            s.setQueryTimeout(5);
            try (var r=s.executeQuery("""
                    SELECT current_database() ~ '^(task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})$'
                      AND current_user::regrole::oid=relowner
                    FROM pg_class WHERE oid='merchant.return_recipient_mandate'::regclass
                    """)) {
                if (!r.next() || !r.getBoolean(1)) throw denied();
            }
            s.execute("SELECT pg_advisory_xact_lock(730023,1)");
        }
    }

    public static UUID issue(Connection owner, Scope target, Instant until) throws SQLException {
        lock(owner);
        try (var q=owner.prepareStatement("""
                INSERT INTO merchant.return_recipient_mandate
                    (action_id,action_revision,decision_ref,shipment_id,organization_id,facility_id,
                     account_id,membership_id,authority_version,valid_from,valid_until)
                SELECT a.action_id,a.revision,a.revision_id,s.id,s.organization_id,s.facility_id,
                       m.account_id,m.id,m.authority_version,clock_timestamp(),?
                FROM orders.shipment_action_revision a
                JOIN orders.pilot_shipment s ON s.id=a.shipment_id
                JOIN merchant.organization o ON o.id=s.organization_id
                JOIN merchant.facility f ON (f.id,f.organization_id)=(s.facility_id,o.id)
                JOIN merchant.membership m ON m.organization_id=o.id
                WHERE a.kind='RETURN' AND a.decision='APPROVED' AND a.revision=2
                  AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                  AND a.action_id=? AND a.revision=? AND s.id=? AND o.id=? AND f.id=?
                  AND m.account_id=? AND m.id=? AND o.environment='TEST' AND o.state='ACTIVE'
                  AND m.state='ACTIVE' AND f.state='ACTIVE' AND s.booking_state='CONFIRMED'
                  AND NOT EXISTS (SELECT FROM orders.shipment_action_revision newer
                      WHERE newer.action_id=a.action_id AND newer.revision>a.revision)
                RETURNING event_id
                """)) {
            q.setObject(1,OffsetDateTime.ofInstant(until,ZoneOffset.UTC));
            q.setObject(2,target.action()); q.setLong(3,target.revision()); q.setObject(4,target.shipment());
            q.setObject(5,target.organization()); q.setObject(6,target.facility());
            q.setObject(7,target.account()); q.setObject(8,target.membership());
            try (var result=q.executeQuery()) {
                if (!result.next()) throw denied();
                return result.getObject(1,UUID.class);
            }
        }
    }

    public static void revoke(Connection owner, UUID event) throws SQLException {
        lock(owner);
        try (var q=owner.prepareStatement("""
                INSERT INTO merchant.return_recipient_mandate
                    (action_id,action_revision,decision_ref,shipment_id,organization_id,facility_id,
                     account_id,membership_id,authority_version,valid_from,valid_until,issued_event)
                SELECT action_id,action_revision,decision_ref,shipment_id,organization_id,facility_id,
                       account_id,membership_id,authority_version,valid_from,valid_until,event_id
                FROM merchant.return_recipient_mandate
                WHERE event_id=? AND issued_event IS NULL
                """)) {
            q.setObject(1,event);
            if (q.executeUpdate()!=1) throw denied();
        }
    }

    private static SecurityException denied() { return new SecurityException("TEST_MANDATE_NOT_ISSUED"); }
}
