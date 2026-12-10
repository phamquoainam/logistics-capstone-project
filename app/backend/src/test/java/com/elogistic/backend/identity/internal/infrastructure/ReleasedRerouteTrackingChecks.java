package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences.LifecycleOccurrence;
import com.elogistic.backend.dispatch.api.LinehaulOccurrences.LifecycleType;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcBusinessWorkspaces;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcShipmentNoticeRecipients;
import com.elogistic.backend.notifications.internal.infrastructure.JdbcShipmentNotices;
import com.elogistic.backend.orders.api.PublicShipmentTracking.MilestoneType;
import com.elogistic.backend.orders.api.PublicShipmentTracking.Progress;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCompletedDeliveryOccurrences;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPilotHandling;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPublicShipmentTracking;
import com.elogistic.backend.orders.internal.infrastructure.JdbcShipmentNoticeBindings;
import com.elogistic.backend.workflow.internal.PublicDeliveryMilestones;
import com.elogistic.backend.workflow.internal.PublicLinehaulMilestones;
import com.elogistic.backend.workflow.internal.RetainedShipmentNotices;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

final class ReleasedRerouteTrackingChecks {
    static void verify(DataSource source, List<Label> labels) {
        var manager = new DataSourceTransactionManager(source);
        manager.setEnforceReadOnly(true);
        var read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        var transport = new JdbcLinehaulOccurrences(source, true, "TEST", true);
        var deliveries = new JdbcCompletedDeliveryOccurrences(source, "TEST", () -> true);
        var retained = new PublicDeliveryMilestones(source,
                new PublicLinehaulMilestones(source, transport, true), () -> deliveries, () -> true);
        var tracking = new JdbcPublicShipmentTracking(source, new JdbcPilotHandling(source, true, "TEST"), true);
        var parcelsByShipment = labels.stream().collect(Collectors.groupingBy(Label::shipmentId,
                Collectors.mapping(Label::parcelId, Collectors.toSet())));
        assertFalse(parcelsByShipment.isEmpty());
        var jdbc = new JdbcTemplate(source);
        parcelsByShipment.forEach((shipment, parcels) -> read.executeWithoutResult(status -> {
            // The fixture reads its own share reference without persisting or logging the lookup credential.
            String reference = jdbc.queryForObject(
                    "SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=?", String.class, shipment);
            var page = transport.forShipmentLifecycle(shipment, 0, 50);
            assertNull(page.nextPosition());
            var received = page.items().stream().filter(e -> e.type() == LifecycleType.RECEIVING_CONFIRMED).toList();
            assertEquals(2, received.stream().map(LifecycleOccurrence::tripId).distinct().count());
            LifecycleOccurrence finalReceipt = received.getLast();
            Set<UUID> finalParcels = received.stream().filter(e -> e.tripId().equals(finalReceipt.tripId()))
                    .flatMap(e -> e.parcelIds().stream()).collect(Collectors.toSet());
            assertEquals(parcels, finalParcels);
            var view = tracking.lookupDelivery(reference, retained);
            assertEquals(Progress.MOVEMENT_RECORDED, view.progress());
            assertEquals(List.of(MilestoneType.BOOKING_CONFIRMED, MilestoneType.STATION_ACCEPTED,
                    MilestoneType.HANDOVER_RECORDED, MilestoneType.DEPARTURE_RECORDED, MilestoneType.ARRIVAL_RECORDED,
                    MilestoneType.RECEIVING_RECORDED), view.milestones().stream().map(m -> m.type()).toList());
            assertEquals(finalReceipt.occurredAt(), view.milestones().getLast().occurredAt());
        }));
        verifyRetainedNotices(source, transport, parcelsByShipment.keySet());
    }

    private static void verifyRetainedNotices(DataSource source, JdbcLinehaulOccurrences transport, Set<UUID> shipments) {
        var recipients = new JdbcShipmentNoticeRecipients(source,
                new JdbcBusinessWorkspaces(source, true, "TEST"), true, "TEST");
        var consumer = new RetainedShipmentNotices(source, transport, new JdbcShipmentNoticeBindings(source, true),
                recipients, new JdbcCustomerRecipientEligibility(source), new JdbcShipmentNotices(source, Clock.systemUTC()), true);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var jdbc = new JdbcTemplate(source);
        for (UUID shipment : shipments) {
            var events = tx.execute(status -> transport.forShipmentLifecycle(shipment, 0, 50).items());
            for (var event : events) {
                // Redelivery uses the same persisted occurrence in a new worker transaction.
                tx.executeWithoutResult(status -> consumer.process(event.id()));
                tx.executeWithoutResult(status -> consumer.process(event.id()));
                String type = switch (event.type()) {
                    case HANDOVER_CONFIRMED -> "HANDOVER";
                    case RECEIVING_CONFIRMED -> "RECEIVING";
                    case DEPARTED, ARRIVED -> null;
                };
                var count = jdbc.queryForObject("SELECT count(*) FROM notification.shipment_notice WHERE source_event_id=?",
                        Integer.class, event.id());
                assertEquals(type == null ? 0 : 1, count);
                if (type != null) {
                    assertEquals(1, jdbc.queryForObject("""
                        SELECT count(*) FROM notification.shipment_notice n
                        JOIN orders.pilot_shipment s ON s.id=n.shipment_id
                        LEFT JOIN merchant.organization o ON o.id=s.organization_id
                        LEFT JOIN merchant.membership m ON m.id=o.initial_owner_membership_id AND m.organization_id=o.id AND m.role='OWNER'
                        WHERE n.source_event_id=? AND n.shipment_id=? AND n.source_kind='TRANSFER' AND n.notice_type=?
                          AND n.state='PUBLISHED' AND n.attempts=1 AND n.read_at IS NULL
                          AND n.owner_kind=s.owner_type AND n.organization_id IS NOT DISTINCT FROM s.organization_id
                          AND n.facility_id IS NOT DISTINCT FROM s.facility_id
                          AND n.recipient_account_id=CASE WHEN s.owner_type='PERSONAL' THEN s.owner_id ELSE m.account_id END
                        """, Integer.class, event.id(), shipment, type));
                }
            }
        }
    }

    private ReleasedRerouteTrackingChecks() {}
}
