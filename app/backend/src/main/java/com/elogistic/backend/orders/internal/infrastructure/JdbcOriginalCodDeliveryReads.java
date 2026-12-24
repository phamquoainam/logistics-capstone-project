package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import com.elogistic.backend.orders.api.OriginalCodDeliveryReads;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Unregistered. Requires both the delivery source and COD recovery policy to be active. */
public final class JdbcOriginalCodDeliveryReads implements OriginalCodDeliveryReads {
    private final JdbcCompletedDeliveryOccurrences completions;
    private final JdbcTemplate jdbc;
    private final String environment;

    public JdbcOriginalCodDeliveryReads(DataSource source, String environment, BooleanSupplier ready) {
        this.environment = environment;
        completions = new JdbcCompletedDeliveryOccurrences(source, environment, ready);
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
    }

    // Reuse the V74 proof, including the original reservation and terminal event.
    // Count independently of evidence joins so one missing POD invalidates the entire load.
    private static final String QUERY = """
        SELECT a.accepted_pod_id, a.custody_version,
               (SELECT count(*) FROM orders.pilot_parcel all_items
                WHERE all_items.shipment_id=a.shipment_id) AS expected_count,
        """ + JdbcCompletedDeliveryOccurrences.COMPLETION_FACTS + """
          AND a.actor_id=? AND a.site_id=? AND a.delivered_attested
          AND e.site_id=a.site_id AND r.site_id=a.site_id
          AND e.release_movement_id=a.release_movement_id AND r.release_movement_id=a.release_movement_id
          AND e.custody_version=a.custody_version AND r.custody_version=a.custody_version
          AND EXISTS (SELECT 1 FROM orders.cod_delivery_attempt g
                      WHERE g.id=? AND g.obligation_id=? AND g.revision=1
                        AND g.shipment_id=a.shipment_id AND g.environment=a.environment
                        AND g.courier_id=a.actor_id AND g.site_id=a.site_id
                        AND g.assignment_id=a.assignment_id AND g.assignment_version=a.assignment_version
                        AND g.release_movement_id=a.release_movement_id)
          AND EXISTS (SELECT 1 FROM orders.pilot_parcel p
                      WHERE p.id=a.parcel_id AND p.shipment_id=a.shipment_id)
          AND NOT EXISTS (SELECT 1 FROM orders.terminal_delivery_revision newer
                          WHERE newer.parcel_id=a.parcel_id AND newer.revision>t.revision)
          ORDER BY a.parcel_id
        """;

    private List<Item> load(UUID courier, UUID site, UUID group, UUID obligation) {
        try {
            completions.available();
            return jdbc.query(QUERY, rs -> {
                var rows = new java.util.ArrayList<Item>();
                var seen = new HashSet<UUID>();
                long expected = 0;
                while (rs.next()) {
                    var event = JdbcCompletedDeliveryOccurrences.event(rs);
                    if (!seen.add(event.binding().parcelId())) throw new Unavailable();
                    expected = rs.getLong("expected_count");
                    rows.add(new Item(event, rs.getObject("accepted_pod_id", UUID.class), rs.getLong("custody_version")));
                }
                if (rows.isEmpty() || rows.size() != expected) throw new Unavailable();
                return List.copyOf(rows);
            }, environment, courier, site, group, obligation);
        } catch (DataAccessException | IllegalArgumentException invalid) {
            throw new Unavailable();
        }
    }

    /** Deliberately not a bean. Reuse only the physical delivery facts, not Native authority. */
    public static Remittance forRemittance(DataSource source, String environment, BooleanSupplier ready) {
        if (!"TEST".equals(environment)) throw new Unavailable();
        var history = new JdbcOriginalCodDeliveryReads(source, environment, ready);
        return history::remittanceGroup;
    }

    private Remittance.Group remittanceGroup(Remittance.Proof proof, UUID courier, UUID shipment,
                                               UUID attempt, UUID obligation) {
        if (proof == null || !TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        for (var id : new UUID[]{courier, shipment, attempt, obligation})
            if (id == null || id.equals(new UUID(0, 0))) throw new Unavailable();
        var tx = completions.physical();
        Runnable authorized = () -> {
            completions.same(tx);
            proof.requireCurrent(tx.holder(), environment, courier, shipment, attempt, obligation);
            completions.same(tx);
        };
        authorized.run();
        var snapshot = confirmed(courier, shipment, attempt, obligation);
        authorized.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                completions.same(tx);
                if (!snapshot.equals(confirmed(courier, shipment, attempt, obligation))) throw new Unavailable();
                completions.same(tx);
            }
        });
        return snapshot;
    }

    private Remittance.Group confirmed(UUID courier, UUID shipment, UUID attempt, UUID obligation) {
        completions.available();
        var sites = jdbc.query("""
                SELECT site_id FROM orders.cod_delivery_attempt
                 WHERE id=? AND environment=? AND courier_id=? AND shipment_id=? AND obligation_id=? AND revision=1
                """, (r, n) -> r.getObject(1, UUID.class), attempt, environment, courier, shipment, obligation);
        if (sites.size() != 1 || sites.getFirst() == null) throw new Unavailable();
        var site = sites.getFirst();
        var items = load(courier, site, attempt, obligation);
        if (items.stream().anyMatch(item -> !shipment.equals(item.event().binding().shipmentId()))) throw new Unavailable();
        return new Remittance.Group(site, items);
    }

    @Override public List<Item> requireCompleted(Access access, UUID courier, UUID site, UUID group, UUID obligation) {
        if (access == null || !TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        for (var id : new UUID[]{courier, site, group, obligation})
            if (id == null || id.equals(new UUID(0, 0))) throw new Unavailable();
        var tx = completions.physical();
        Runnable authorized = () -> {
            completions.same(tx);
            access.requireOriginal(tx.holder(), environment, courier, site, group, obligation);
            completions.same(tx);
        };
        authorized.run();
        var snapshot = load(courier, site, group, obligation);
        authorized.run();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                completions.same(tx);
                if (!snapshot.equals(load(courier, site, group, obligation))) throw new Unavailable();
                completions.same(tx);
            }
        });
        return snapshot;
    }

    @Override public UUID originalStation(com.elogistic.backend.orders.api.CourierDeliveryCompletions.Access access,
                                          UUID assignment, UUID shipment) {
        if (access == null || !TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        var tx = completions.physical();
        access.requireCurrent(tx.holder());
        UUID actor = access.accountId();
        for (var id : new UUID[]{actor, assignment, shipment})
            if (id == null || id.equals(new UUID(0, 0))) throw new Unavailable();
        if (!environment.equals(access.environment())) throw new Unavailable();
        UUID station = station(actor, assignment, shipment);
        completions.same(tx);
        access.requireCurrent(tx.holder());
        if (!actor.equals(access.accountId()) || !environment.equals(access.environment())) throw new Unavailable();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                completions.same(tx);
                if (!station.equals(station(actor, assignment, shipment))) throw new Unavailable();
                completions.same(tx);
            }
        });
        return station;
    }

    private UUID station(UUID actor, UUID assignment, UUID shipment) {
        try {
            var ids = jdbc.query("""
                SELECT site_id FROM orders.cod_delivery_attempt
                WHERE shipment_id=? AND environment=? AND courier_id=? AND assignment_id=? AND revision=1
                """, (r, n) -> r.getObject(1, UUID.class), shipment, environment, actor, assignment);
            if (ids.size() != 1 || ids.getFirst() == null || ids.getFirst().equals(new UUID(0, 0))) throw new Unavailable();
            return ids.getFirst();
        } catch (DataAccessException unavailable) {
            throw new Unavailable();
        }
    }
}
