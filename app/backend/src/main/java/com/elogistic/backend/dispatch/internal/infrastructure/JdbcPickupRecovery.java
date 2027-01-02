package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupAssignmentCommands;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Recovery;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Code.*;

/** V113. Enter only under the original sender or Station authorization on this transaction. */
final class JdbcPickupRecovery {
    private JdbcPickupRecovery() {}

    static Recovery status(JdbcTemplate jdbc, Snapshot current) {
        var states = jdbc.query("""
                SELECT EXISTS (SELECT FROM dispatch.pickup_assignment c
                   WHERE c.kind='CONSENT' AND c.recovery_assignment=a.entry_id AND c.recovery_start>clock_timestamp())
                FROM dispatch.pickup_assignment a
                WHERE a.kind='ASSIGN' AND a.request_id=? AND a.request_revision=? AND a.shipment_id=?
                  AND a.station_id=? AND a.station_version=?
                  AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                    AND newer.request_revision=a.request_revision AND newer.kind IN ('ASSIGN','REVOKE')
                    AND newer.recorded_at>=a.recorded_at AND newer.assignment_version>a.assignment_version)
                  AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment e WHERE e.kind='CLOSE' AND e.recovery_assignment=a.entry_id)
                  AND NOT EXISTS (SELECT FROM dispatch.pilot_custody h WHERE h.shipment_id=a.shipment_id)
                  AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.shipment_id=a.shipment_id AND p.kind='COLLECT')
                  AND (EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=a.entry_id AND p.kind='FAIL')
                       OR (clock_timestamp()>=? AND NOT EXISTS (SELECT FROM dispatch.pickup_attempt p WHERE p.assignment_id=a.entry_id)))
                """, (r,n) -> r.getBoolean(1) ? Recovery.PENDING : Recovery.AVAILABLE,
                current.request().id(),current.request().version(),current.booking().shipmentId(),
                current.station().id(),current.station().version(),Timestamp.from(current.slot().end()));
        return states.size()==1 ? states.getFirst() : null;
    }

    static Instant consent(JdbcTemplate jdbc, Snapshot current, Snapshot next, UUID sender, UUID key) {
        var request = current.request();
        var slot = next.slot();
        var prior = jdbc.query("""
                SELECT recorded_at, (request_id,request_revision,recovery_slot,recovery_slot_version)=(?,?,?,?)
                FROM dispatch.pickup_assignment WHERE kind='CONSENT' AND recovery_sender=? AND operation_key=?
                """, (r,n) -> {
                    if (!r.getBoolean(2)) throw new IllegalStateException("PICKUP_KEY_CONFLICT");
                    return r.getTimestamp(1).toInstant();
                }, request.id(),request.version(),slot.ref().id(),slot.ref().version(),sender,key);
        if (!prior.isEmpty()) return prior.getFirst();
        return jdbc.queryForObject("""
                INSERT INTO dispatch.pickup_assignment
                 (entry_id,kind,request_id,request_revision,shipment_id,station_id,station_version,operation_key,
                  recovery_assignment,recovery_sender,recovery_slot,recovery_slot_version,recovery_coverage,
                  recovery_coverage_version,recovery_start,recovery_end,recovery_zone)
                SELECT ?,'CONSENT',request_id,request_revision,shipment_id,station_id,station_version,?,
                  entry_id,?,?,?,?,?,?,?,?
                FROM dispatch.pickup_assignment a WHERE kind='ASSIGN' AND request_id=? AND request_revision=?
                  AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment newer WHERE newer.request_id=a.request_id
                    AND newer.request_revision=a.request_revision AND newer.kind IN ('ASSIGN','REVOKE')
                    AND newer.recorded_at>=a.recorded_at AND newer.assignment_version>a.assignment_version)
                RETURNING recorded_at
                """, Timestamp.class,UUID.randomUUID(),key,sender,slot.ref().id(),slot.ref().version(),next.coverage().id(),
                next.coverage().version(),Timestamp.from(slot.start()),Timestamp.from(slot.end()),slot.zone().getId(),
                request.id(),request.version()).toInstant();
    }

    private static final RowMapper<com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery> ROW =
            (r,n) -> new com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery(
                r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getLong(3),
                r.getTimestamp(4).toInstant(),r.getTimestamp(5).toInstant(),r.getString(6));

    static List<com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery> pending(JdbcTemplate jdbc, Ref station, UUID actor) {
        return jdbc.query("""
                SELECT c.entry_id,c.request_id,c.request_revision,c.recovery_start,c.recovery_end,c.recovery_zone
                FROM dispatch.pickup_assignment c JOIN dispatch.pickup_assignment a ON a.entry_id=c.recovery_assignment
                WHERE c.kind='CONSENT' AND c.station_id=? AND c.station_version=?
                 AND c.recovery_sender<>? AND a.courier_id<>? AND c.recovery_start>clock_timestamp()
                 AND NOT EXISTS (SELECT FROM dispatch.pickup_assignment e WHERE e.recovery_assignment=a.entry_id
                     AND (e.kind='CLOSE' OR e.kind='CONSENT' AND e.recorded_at>c.recorded_at))
                ORDER BY c.recovery_start,c.entry_id LIMIT 25
                """, ROW,station.id(),station.version(),actor,actor);
    }

    static com.elogistic.backend.dispatch.api.PickupPoolReads.Recovery confirm(
            JdbcTemplate jdbc, Ref station, UUID actor, UUID consent, UUID key) {
        // Match the assignment writer: Station, request and only then the actor key.
        var targets = jdbc.query("""
                SELECT request_id FROM dispatch.pickup_assignment WHERE kind='CONSENT' AND entry_id=?
                   AND station_id=? AND station_version=? AND recovery_sender<>?
                """,(r,n) -> r.getObject(1,UUID.class),consent,station.id(),station.version(),actor);
        if (targets.size()!=1) throw new PickupAssignmentCommands.Rejected(PRECONDITION_STALE);
        PickupJdbc.lock(jdbc,"orders.pickup_request_revision/v1:" + targets.getFirst());
        PickupJdbc.lock(jdbc,"dispatch.pickup_assignment_command/v1:" + actor + ":" + key);
        var prior = jdbc.query("""
                SELECT recovery_consent,request_id,request_revision,recovery_start,recovery_end,recovery_zone,
                       kind='CLOSE' AND station_id=? AND station_version=? AND recovery_consent=?
                FROM dispatch.pickup_assignment WHERE dispatcher_id=? AND operation_key=?
                """, (r,n) -> {
                    if (!r.getBoolean(7)) throw new PickupAssignmentCommands.Rejected(IDEMPOTENCY_CONFLICT);
                    return ROW.mapRow(r,n);
                },station.id(),station.version(),consent,actor,key);
        if (!prior.isEmpty()) return prior.getFirst();
        try {
            var result = jdbc.query("""
                    INSERT INTO dispatch.pickup_assignment
                     (entry_id,kind,request_id,request_revision,shipment_id,station_id,station_version,dispatcher_id,
                      operation_key,recovery_assignment,recovery_consent,recovery_sender,recovery_slot,recovery_slot_version,
                      recovery_coverage,recovery_coverage_version,recovery_start,recovery_end,recovery_zone)
                    SELECT ?,'CLOSE',request_id,request_revision,shipment_id,station_id,station_version,?,?,
                      recovery_assignment,entry_id,recovery_sender,recovery_slot,recovery_slot_version,
                      recovery_coverage,recovery_coverage_version,recovery_start,recovery_end,recovery_zone
                    FROM dispatch.pickup_assignment WHERE kind='CONSENT' AND entry_id=? AND station_id=? AND station_version=?
                    RETURNING recovery_consent,request_id,request_revision,recovery_start,recovery_end,recovery_zone
                    """, ROW,UUID.randomUUID(),actor,key,consent,station.id(),station.version());
            if (result.size()!=1) throw new PickupAssignmentCommands.Rejected(PRECONDITION_STALE);
            return result.getFirst();
        } catch (org.springframework.dao.DataIntegrityViolationException stale) {
            throw new PickupAssignmentCommands.Rejected(PRECONDITION_STALE);
        }
    }
}
