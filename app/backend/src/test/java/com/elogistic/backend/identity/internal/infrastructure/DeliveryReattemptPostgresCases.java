package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * V94 component probe for an isolated, two-item V93 cohort. Call after the first failure
 * commits. The caller supplies the owning Orders command and its verification callback.
 * Direct inserts exercise the storage boundary, not an application command or an HTTP route.
 */
final class DeliveryReattemptPostgresCases {
    @FunctionalInterface
    interface Approval {
        Revision approve(OperationalStaffAdmission.Context actor, UUID key);
    }

    private enum Case { OTHER, FAKE, MOVEMENT, KEY, MISSING, ROLLBACK, VALID, NO_FINANCE }

    private static byte[] digest(UUID key) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(key.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void verify(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b, UUID courier,
                       UUID other, Revision attempt, Approval approval) {
        exercise(data, ops, site, b, courier, other, attempt, approval,
                Case.OTHER, Case.FAKE, Case.MOVEMENT, Case.KEY, Case.MISSING, Case.ROLLBACK, Case.VALID);
    }

    /** Run only on the isolated Business cohort before Finance V91 is installed. */
    static void verifyMissingFinance(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b,
                                     UUID courier, UUID other, Revision attempt, Approval approval) {
        var jdbc = new JdbcTemplate(data);
        assertEquals("BUSINESS", jdbc.queryForObject(
                "SELECT owner_type FROM orders.pilot_shipment WHERE id=?", String.class, b.shipmentId()));
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
                "SELECT to_regclass('finance.cod_obligation') IS NULL", Boolean.class));
        String revisions = """
                SELECT parcel_id, assignment_id, assignment_version, revision
                FROM dispatch.delivery_assignment_revision WHERE shipment_id=? ORDER BY parcel_id, revision
                """;
        var original = jdbc.queryForList(revisions, b.shipmentId());
        exercise(data, ops, site, b, courier, other, attempt, approval, Case.NO_FINANCE);
        assertEquals(original, jdbc.queryForList(revisions, b.shipmentId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_attempt", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        System.out.println("CUR07 business missing_finance blocked=true history_same=true terminal_writes=0");
    }

    private static void exercise(DataSource data, OperationalStaffAdmission ops, UUID site, Binding b,
                                 UUID courier, UUID other, Revision attempt, Approval approval, Case... cases) {
        var jdbc = new JdbcTemplate(data);
        String custody = """
                SELECT parcel_id, current_courier_id, current_movement_id, custody_version
                FROM dispatch.pilot_custody WHERE shipment_id=? ORDER BY parcel_id
                """;
        var before = jdbc.queryForList(custody, b.shipmentId());
        assertEquals(2, before.size());
        for (var held : before) assertEquals(courier, held.get("current_courier_id"));
        var row = jdbc.queryForMap("""
                SELECT id, assignment_id, assignment_version, release_operation_id, movement_id, custody_version
                FROM orders.failed_delivery_source WHERE parcel_id=? AND shipment_id=? AND courier_id=?
                """, b.parcelId(), b.shipmentId(), courier);
        var key = randomUUID();
        var next = randomUUID();
        for (Case variant : cases) {
            try {
                ops.execute("scoped-issued-ops", randomUUID(), c -> {
                    var decision = approval.approve(c, key);
                    assertEquals(3, decision.version());
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment(id,version,site_id,courier_id,environment,state,operation,
                        actor_id,session_id,security_version,operation_key,receipt_id,payload_digest,created_at)
                        VALUES (?,1,?,?,'TEST','ASSIGNED','CREATE',?,?,?,?,?,?,clock_timestamp())
                        """,next,site,(variant == Case.OTHER)?other:courier,c.actor().accountId(),c.sessionId(),c.actor().securityVersion(),
                        (variant == Case.KEY)?randomUUID():key,randomUUID(),digest(key));
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_reattempt_link(assignment_id,assignment_version,original_id,original_version,
                        shipment_id,parcel_id,source_id,attempt_id,decision_id,release_operation_id,movement_id,custody_version)
                        VALUES (?,1,?,?,?,?,?,?,?,?,?,?)
                        """,next,row.get("assignment_id"),row.get("assignment_version"),b.shipmentId(),b.parcelId(),row.get("id"),
                        attempt.id(),(variant == Case.FAKE)?randomUUID():decision.id(),row.get("release_operation_id"),
                        (variant == Case.MOVEMENT)?randomUUID():row.get("movement_id"),row.get("custody_version"));
                    if (variant == Case.MISSING) return 0;
                    jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment_item(assignment_id,assignment_version,parcel_id,shipment_id,custody_version)
                        VALUES (?,1,?,?,?)
                        """,next,b.parcelId(),b.shipmentId(),row.get("custody_version"));
                    assertEquals(1,jdbc.update("""
                        INSERT INTO dispatch.delivery_assignment_revision(parcel_id,shipment_id,revision,source_reference,booking_operation_key,
                             observation,created_at,assignment_id,assignment_version)
                        SELECT r.parcel_id,r.shipment_id,r.revision+1,r.source_reference,r.booking_operation_key,'ACTIVE',h.created_at,h.id,1
                        FROM dispatch.delivery_assignment h CROSS JOIN dispatch.delivery_assignment_revision r WHERE h.id=? AND r.parcel_id=?
                        ORDER BY r.revision DESC LIMIT 1
                        """,next,b.parcelId()));
                    if (variant == Case.ROLLBACK) throw new IllegalArgumentException("ROLLBACK");
                    return 1;
                });
                assertEquals(Case.VALID, variant);
            } catch (RuntimeException ex) {
                String expected = switch (variant) {
                    case VALID -> throw ex;
                    case NO_FINANCE -> "REATTEMPT_COD_SOURCE_REQUIRED";
                    case ROLLBACK -> "ROLLBACK";
                    case MISSING -> "DELIVERY_ASSIGNMENT_SET_INCOMPLETE";
                    default -> "REATTEMPT_DECISION_REQUIRED";
                };
                Throwable cause = ex;
                while (cause.getCause() != null) cause = cause.getCause();
                if (variant == Case.NO_FINANCE
                        && (!(cause instanceof java.sql.SQLException sql) || !"23514".equals(sql.getSQLState()))) throw ex;
                if (cause.getMessage() == null || !cause.getMessage().contains(expected)) throw ex;
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
                assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment WHERE id=?", Integer.class, next));
            }
            assertEquals(before, jdbc.queryForList(custody, b.shipmentId()));
            System.out.println("CUR07 " + variant + " custody_same=true");
        }
        if (cases.length == 1 && cases[0] == Case.NO_FINANCE) return;
        // Simulate losing the response after commit. Recover by the original key before any retry.
        var recovered = ops.execute("scoped-issued-ops", randomUUID(), c -> {
            var decision = approval.approve(c, key);
            return jdbc.queryForObject("""
                    SELECT l.assignment_id
                    FROM dispatch.delivery_reattempt_link l
                    JOIN dispatch.delivery_assignment a ON a.id=l.assignment_id AND a.version=l.assignment_version
                    WHERE a.actor_id=? AND a.operation_key=? AND a.site_id=? AND a.courier_id=?
                      AND l.decision_id=? AND l.attempt_id=? AND l.parcel_id=? AND l.shipment_id=?
                    """, UUID.class, c.actor().accountId(), key, site, courier, decision.id(), attempt.id(),
                    b.parcelId(), b.shipmentId());
        });
        assertEquals(next, recovered);
        assertEquals(before, jdbc.queryForList(custody, b.shipmentId()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders.failed_delivery_disposition", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_reattempt_link", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM dispatch.delivery_assignment_item WHERE assignment_id=?", Integer.class, next));
        var current = jdbc.queryForMap("""
                SELECT DISTINCT ON (parcel_id) assignment_id, assignment_version, observation
                FROM dispatch.delivery_assignment_revision WHERE parcel_id=? ORDER BY parcel_id, revision DESC
                """, b.parcelId());
        assertEquals(next, current.get("assignment_id"));
        assertEquals(1L, current.get("assignment_version"));
        assertEquals("ACTIVE", current.get("observation"));
        assertEquals(row.get("assignment_id"), jdbc.queryForObject("""
                SELECT assignment_id FROM dispatch.delivery_assignment_revision
                WHERE shipment_id=? AND parcel_id<>? ORDER BY revision DESC LIMIT 1
                """, UUID.class, b.shipmentId(), b.parcelId()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders.delivery_attempt", Integer.class));
        System.out.println("CUR07 exact parcel active=true sibling_same=true original_decision=true terminal_writes=0");
    }
}
