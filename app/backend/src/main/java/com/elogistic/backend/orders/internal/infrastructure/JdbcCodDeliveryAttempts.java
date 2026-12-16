package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CodDeliveryAttempts;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Operation;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Unregistered. The Finance receipt, V74 writes and V91 group must commit together. */
public final class JdbcCodDeliveryAttempts implements CodDeliveryAttempts {
    private final JdbcCompletedDeliveryOccurrences completions;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcCodDeliveryAttempts(DataSource source, String environment, BooleanSupplier ready) {
        this.environment = environment;
        completions = new JdbcCompletedDeliveryOccurrences(source, environment, ready);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    // Start from booked parcels so one absent, stale or foreign proof cannot shrink the set.
    private static final String PODS = """
        SELECT p.id, e.id, e.custody_version
          FROM orders.pilot_parcel p
          LEFT JOIN (orders.delivery_pod_evidence e
               JOIN orders.delivery_pod_reservation r ON r.id=e.reservation_id AND r.id=e.id
                AND r.actor_id=e.actor_id AND r.site_id=e.site_id AND r.environment=e.environment
                AND r.assignment_id=e.assignment_id AND r.assignment_version=e.assignment_version
                AND r.release_movement_id=e.release_movement_id AND r.custody_version=e.custody_version
                AND r.shipment_id=e.shipment_id AND r.parcel_id=e.parcel_id
                AND r.server_object_id=e.server_object_id AND r.declared_mime=e.actual_mime
                AND r.declared_bytes=e.actual_bytes AND r.declared_sha256=e.actual_sha256)
            ON p.id=e.parcel_id AND p.shipment_id=e.shipment_id
           AND e.environment=? AND e.site_id=? AND e.actor_id=? AND e.assignment_id=?
           AND e.assignment_version=? AND e.release_movement_id=? AND e.screening_status='CLEAN'
           AND e.screened_at<=e.accepted_at AND e.accepted_at<=CURRENT_TIMESTAMP
           AND e.retain_until>CURRENT_TIMESTAMP
         WHERE p.shipment_id=?
           AND EXISTS (SELECT 1 FROM orders.terminal_delivery_revision t
                        WHERE t.parcel_id=p.id AND t.shipment_id=p.shipment_id
                          AND t.revision=1 AND t.observation='NONE')
           AND NOT EXISTS (SELECT 1 FROM orders.terminal_delivery_revision newer
                            WHERE newer.parcel_id=p.id AND newer.revision>1)
        """;

    @Override public Attempt preview(Access access, Load load) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        var tx = completions.physical();
        access.requireCurrent(tx.holder(), environment, load);
        completions.same(tx);
        var pods = new TreeMap<UUID, UUID>();
        jdbc.query(PODS, rs -> {
            UUID parcel = rs.getObject(1, UUID.class);
            UUID pod = rs.getObject(2, UUID.class);
            if (pod == null || !Long.valueOf(rs.getLong(3)).equals(load.custody().get(parcel))
                    || rs.wasNull() || pods.put(parcel, pod) != null) throw new Unavailable();
        }, environment, load.site(), load.courier(), load.assignment().assignmentId(),
                load.assignment().assignmentVersion(), load.movement(), load.shipment());
        if (!pods.keySet().equals(load.custody().keySet())) throw new Unavailable();
        access.requireCurrent(tx.holder(), environment, load);
        completions.same(tx);
        return new Attempt(groupId(load, pods), load, pods);
    }

    // UUIDv8 from canonical server facts. It survives reload without a write or a
    // synthetic attempt. Possession of this value is never authorization.
    private UUID groupId(Load load, TreeMap<UUID, UUID> pods) {
        var key = new StringBuilder("orders.cod_delivery_attempt/v1/").append(environment)
                .append('/').append(load.shipment()).append('/').append(load.courier()).append('/').append(load.site())
                .append('/').append(load.assignment().assignmentId()).append('/').append(load.assignment().assignmentVersion())
                .append('/').append(load.movement());
        pods.forEach((parcel, pod) -> key.append('/').append(parcel).append('/').append(load.custody().get(parcel))
                .append('/').append(pod));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.toString().getBytes(StandardCharsets.US_ASCII));
            var bits = ByteBuffer.wrap(hash);
            return new UUID((bits.getLong() & 0xffffffffffff0fffL) | 0x8000L,
                    (bits.getLong() & 0x3fffffffffffffffL) | 0x8000000000000000L);
        } catch (NoSuchAlgorithmException failure) {
            throw new Unavailable();
        }
    }

    @Override public void complete(Confirmation access, Attempt expected, UUID obligation) {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || obligation == null || obligation.equals(new UUID(0, 0))) throw new Unavailable();
        var tx = completions.physical();
        var holder = tx.holder();
        var load = expected.load();
        try {
            if (!expected.equals(preview(access, load))) throw new Unavailable();
            var items = Map.copyOf(access.requireConfirmed(holder, expected, obligation));
            completions.same(tx);
            if (!items.keySet().equals(expected.pods().keySet())) throw new Unavailable();
            var ordered = new TreeMap<>(items);
            ordered.forEach((id, item) -> verify(holder, expected, id, item, false));
            for (var entry : ordered.entrySet()) {
                var id = entry.getKey();
                var item = entry.getValue();
                access.requireCurrent(holder, environment, load);
                completions.same(tx);
                verify(holder, expected, id, item, false);
                // The externally recoverable key belongs to Finance. Each V74
                // operation has a separate internal key in this single transaction.
                UUID key = UUID.randomUUID();
                var pod = expected.pods().get(id);
                var receipt = item.pending().complete(key, pod, true, item.release());
                if (receipt.requireBinding(Operation.COMPLETE, key, pod, id).replayed()) throw new Unavailable();
                verify(holder, expected, id, item, true);
            }
            access.requireCurrent(holder, environment, load);
            completions.same(tx);
            if (jdbc.update("""
                INSERT INTO orders.cod_delivery_attempt
                    (id,revision,obligation_id,shipment_id,environment,site_id,courier_id,
                     assignment_id,assignment_version,release_movement_id)
                VALUES (?,?,?,?,?,?,?,?,?,?)
                """, expected.id(), expected.revision(), obligation, load.shipment(), environment, load.site(),
                    load.courier(), load.assignment().assignmentId(), load.assignment().assignmentVersion(),
                    load.movement()) != 1) throw new Unavailable();
            ordered.forEach((id, item) -> verify(holder, expected, id, item, true));
            access.requireCurrent(holder, environment, load);
            completions.same(tx);
        } catch (RuntimeException | Error failure) {
            holder.setRollbackOnly();
            throw failure;
        }
    }

    private static void verify(Object holder, Attempt attempt, UUID parcel, Parcel item, boolean completed) {
        var load = attempt.load();
        var binding = new Binding(parcel, load.shipment());
        var release = item.release();
        release.requireCurrent(holder);
        release.requireExact(load.assignment(), binding);
        item.pending().requireCurrent(holder);
        var detail = item.pending().detail();
        if (!load.courier().equals(release.courierId()) || !load.site().equals(release.siteId())
                || !load.movement().equals(release.releaseMovementId())
                || load.custody().get(parcel) != release.currentCustodyVersion()
                || !binding.equals(detail.binding()) || !load.assignment().equals(detail.reference())
                || !attempt.pods().get(parcel).equals(detail.acceptedPodId())
                || detail.state() != (completed ? State.DELIVERED : State.NONE)
                || detail.completionVersion() != (completed ? 2 : 1)) throw new Unavailable();
    }
}
