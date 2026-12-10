package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulOccurrences.LifecycleOccurrence;
import com.elogistic.backend.dispatch.api.LinehaulOccurrences.LifecycleType;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences;
import com.elogistic.backend.orders.api.PublicShipmentTracking.MilestoneType;
import com.elogistic.backend.orders.api.PublicShipmentTracking.Progress;
import com.elogistic.backend.orders.api.StationParcelReads.Label;
import com.elogistic.backend.orders.internal.infrastructure.JdbcCompletedDeliveryOccurrences;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPilotHandling;
import com.elogistic.backend.orders.internal.infrastructure.JdbcPublicShipmentTracking;
import com.elogistic.backend.workflow.internal.PublicDeliveryMilestones;
import com.elogistic.backend.workflow.internal.PublicLinehaulMilestones;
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
    }

    private ReleasedRerouteTrackingChecks() {}
}
