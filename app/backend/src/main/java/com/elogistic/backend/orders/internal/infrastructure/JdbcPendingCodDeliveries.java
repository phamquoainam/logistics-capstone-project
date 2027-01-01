package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.Pending;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.PendingAccess;
import com.elogistic.backend.orders.api.CodReconciliationDeliveryReads.PendingReads;
import com.elogistic.backend.orders.api.CompletedDeliveryOccurrences.Unavailable;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A V91 obligation without a receipt needs explicit V71 NONE for every original booked parcel. */
public final class JdbcPendingCodDeliveries implements PendingReads {
    private final JdbcTemplate jdbc;
    private final JdbcCompletedDeliveryOccurrences completions;
    private final JdbcTerminalDeliveryFacts terminal;

    public JdbcPendingCodDeliveries(DataSource source, BooleanSupplier ready) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        completions = new JdbcCompletedDeliveryOccurrences(source,"TEST",ready);
        terminal = new JdbcTerminalDeliveryFacts(source,"TEST",ready);
    }

    private List<UUID> members(Pending due) {
        var personal = due.personalAccount()!=null;
        var ids = jdbc.query(personal ? """
            SELECT p.id FROM orders.pilot_shipment s
            JOIN orders.pilot_parcel p ON p.shipment_id=s.id
            JOIN orders.pilot_booking_receipt b ON b.shipment_id=s.id AND b.quote_id=s.quote_id AND b.owner_id=s.owner_id
            WHERE s.id=? AND s.owner_id=? AND s.owner_type='PERSONAL' AND s.organization_id IS NULL AND s.quote_id=?
              AND b.operation_key=? ORDER BY p.id
            """ : """
            SELECT p.id FROM orders.pilot_shipment s
            JOIN orders.pilot_parcel p ON p.shipment_id=s.id
            JOIN orders.organization_booking_receipt b ON b.target_id=s.id AND b.quote_id=s.quote_id
            WHERE s.id=? AND s.organization_id=? AND s.owner_type='BUSINESS' AND s.quote_id=?
              AND b.operation_key=? ORDER BY p.id
            """, (r,n) -> r.getObject(1,UUID.class),due.shipment(),personal ? due.personalAccount() : due.organization(),due.quote(),due.bookingKey());
        if (ids.isEmpty() || new HashSet<>(ids).size()!=ids.size() || ids.contains(null)
                || ids.contains(new UUID(0,0))) throw new Unavailable();
        return List.copyOf(ids);
    }

    private void verify(Pending due, List<UUID> expected) {
        completions.available();
        if (!members(due).equals(expected)) throw new Unavailable();
        var explicit = jdbc.query("""
            SELECT t.parcel_id FROM orders.terminal_delivery_revision t
            JOIN orders.terminal_delivery_source s ON s.reference=t.source_reference
            WHERE t.shipment_id=? AND t.booking_operation_key=? AND t.revision=1 AND t.observation='NONE'
              AND t.attempt_id IS NULL AND t.event_id IS NULL AND t.occurred_at IS NULL
              AND s.environment='TEST' AND s.revision=1 AND s.schema_version='TERMINAL_DELIVERY_SOURCE_1'
              AND s.policy_reference='M4-CURRENT-DELIVERY-FACTS-20261206' AND s.policy_version='1'
              AND NOT EXISTS (SELECT 1 FROM orders.terminal_delivery_revision n
                               WHERE n.parcel_id=t.parcel_id AND n.revision>t.revision)
              AND NOT EXISTS (SELECT 1 FROM orders.delivery_attempt a WHERE a.shipment_id=t.shipment_id)
              AND NOT EXISTS (SELECT 1 FROM orders.delivery_pod_evidence e WHERE e.shipment_id=t.shipment_id)
              AND NOT EXISTS (SELECT 1 FROM orders.cod_delivery_attempt g
                               WHERE g.shipment_id=t.shipment_id OR g.obligation_id=?)
            ORDER BY t.parcel_id
            """, (r,n) -> r.getObject(1,UUID.class),due.shipment(),due.bookingKey(),due.obligation());
        if (!explicit.equals(expected)) throw new Unavailable();
    }

    @Override public List<UUID> requirePending(PendingAccess access) {
        if (access == null || !TransactionSynchronizationManager.isSynchronizationActive()) throw new Unavailable();
        var tx = completions.physical();
        var due = access.requireCurrent(tx.holder());
        completions.same(tx);
        if (due == null || tx.holder().isRollbackOnly()) throw new Unavailable();
        try {
            var ids = members(due);
            ids.stream().sorted(Comparator.comparing(UUID::toString)).forEach(terminal::lockShared);
            // Use a new READ_COMMITTED statement after all locks. Never decide based on the membership probe.
            verify(due,ids);
            completions.same(tx);
            if (!due.equals(access.requireCurrent(tx.holder()))) throw new Unavailable();
            completions.same(tx);
            if (tx.holder().isRollbackOnly()) throw new Unavailable();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    completions.same(tx);
                    verify(due,ids);
                    completions.same(tx);
                }
            });
            return ids;
        } catch (DataAccessException invalid) {
            throw new Unavailable();
        }
    }
}
