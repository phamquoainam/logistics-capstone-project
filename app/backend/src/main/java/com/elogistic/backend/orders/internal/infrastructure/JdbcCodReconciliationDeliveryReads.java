package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Unregistered TEST adapter. Finance owns receipt membership. Orders verifies Booking and retained proofs. */
public final class JdbcCodReconciliationDeliveryReads implements CodReconciliationDeliveryReads {
    private final JdbcCompletedDeliveryOccurrences completions;
    private final JdbcTemplate jdbc;

    public JdbcCodReconciliationDeliveryReads(DataSource source, BooleanSupplier ready) {
        completions = new JdbcCompletedDeliveryOccurrences(source, "TEST", ready);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    private static final String QUERY = """
        SELECT a.accepted_pod_id, a.created_at AS delivered_recorded, t.created_at AS terminal_recorded,
               e.created_at AS pod_recorded,
               (SELECT count(*) FROM orders.pilot_parcel p WHERE p.shipment_id=a.shipment_id) AS booked_count,
        """ + JdbcCompletedDeliveryOccurrences.COMPLETION_FACTS + """
          AND a.shipment_id=? AND a.actor_id=? AND a.delivered_attested
          AND e.site_id=a.site_id AND r.site_id=a.site_id
          AND e.release_movement_id=a.release_movement_id AND r.release_movement_id=a.release_movement_id
          AND e.custody_version=a.custody_version AND r.custody_version=a.custody_version
          AND EXISTS (SELECT 1 FROM orders.pilot_shipment sh
                       JOIN orders.pilot_parcel p ON p.shipment_id=sh.id
                      WHERE sh.id=a.shipment_id AND %s
                        AND p.id=a.parcel_id)
          AND EXISTS (SELECT 1 FROM orders.cod_delivery_attempt g
                      WHERE g.id=? AND g.obligation_id=? AND g.revision=1
                        AND g.shipment_id=a.shipment_id AND g.environment=a.environment
                        AND g.courier_id=a.actor_id AND g.site_id=a.site_id
                        AND g.assignment_id=a.assignment_id AND g.assignment_version=a.assignment_version
                        AND g.release_movement_id=a.release_movement_id)
          AND NOT EXISTS (SELECT 1 FROM orders.terminal_delivery_revision newer
                          WHERE newer.parcel_id=a.parcel_id AND newer.revision>t.revision)
          ORDER BY a.parcel_id
        """;

    private static Instant recorded(ResultSet row, String column) throws SQLException {
        var time = row.getTimestamp(column);
        if (time == null) throw new Unavailable();
        return time.toInstant();
    }

    private List<Timing> read(Collection binding) {
        try {
            completions.available();
            boolean personal = binding.personalAccount() != null;
            var owner = personal ? "sh.owner_id=? AND sh.organization_id IS NULL AND sh.owner_type='PERSONAL'"
                    : "sh.organization_id=? AND sh.owner_type='BUSINESS'";
            return jdbc.query(QUERY.formatted(owner), rows -> {
                var remaining = new HashSet<>(binding.items());
                var result = new ArrayList<Timing>();
                while (rows.next()) {
                    var event = JdbcCompletedDeliveryOccurrences.event(rows);
                    var parcel = event.binding().parcelId();
                    if (rows.getLong("booked_count") != binding.items().size()
                            || !remaining.remove(new Item(parcel, event.attemptId(), rows.getObject("accepted_pod_id", UUID.class)))
                            || event.occurredAt().isAfter(binding.collectedAt())
                            || !recorded(rows, "retain_until").isAfter(binding.collectedAt())) throw new Unavailable();
                    result.add(new Timing(parcel, event.occurredAt(), recorded(rows, "delivered_recorded"),
                            recorded(rows, "terminal_recorded"), recorded(rows, "accepted_at"), recorded(rows, "pod_recorded")));
                }
                if (!remaining.isEmpty()) throw new Unavailable();
                return List.copyOf(result);
            }, "TEST", binding.shipment(), binding.courier(), personal ? binding.personalAccount() : binding.organization(),
                    binding.group(), binding.obligation());
        } catch (DataAccessException | IllegalArgumentException invalid) {
            throw new Unavailable();
        }
    }

    @Override public List<Timing> requireCollected(Access access) {
        if (access == null || !TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        var tx = completions.physical();
        var binding = access.requireCurrent(tx.holder());
        completions.same(tx);
        if (binding == null || tx.holder().isRollbackOnly()) throw new Unavailable();
        var result = read(binding);
        completions.same(tx);
        if (!binding.equals(access.requireCurrent(tx.holder()))) throw new Unavailable();
        completions.same(tx);
        if (tx.holder().isRollbackOnly()) throw new Unavailable();
        // Never invoke escaped public access. Finance and Identity retain their own private checks.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                completions.same(tx);
                if (!result.equals(read(binding))) throw new Unavailable();
                completions.same(tx);
            }
        });
        return result;
    }
}
