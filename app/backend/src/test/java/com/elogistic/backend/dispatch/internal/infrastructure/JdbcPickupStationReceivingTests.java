package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.PickupStationReceiving.*;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JdbcPickupStationReceivingTests {
    private final JdbcStationReceivingScope station = mock(JdbcStationReceivingScope.class);
    private final PickupRequestReads orders = mock(PickupRequestReads.class);
    private final PilotHandling handling = mock(PilotHandling.class);
    private final JdbcPickupStationReceiving port = new JdbcPickupStationReceiving(station, orders, handling);
    private final UUID actor = randomUUID(), site = randomUUID(), proof = randomUUID(), key = randomUUID();
    private final Selection selected = new Selection(new Ref(site, 2), new Ref(randomUUID(), 3),
            new Ref(randomUUID(), 1), new Ref(randomUUID(), 1), proof);
    private final Target target = new Target(actor, selected.station(), selected.request(),
            selected.assignment(), selected.attempt(), proof);
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final UUID scanId = randomUUID();
    private final Instant now = Instant.now();

    @Test void stationResultsExposeOnlyTheSelectedBatchItemsAndReceiptSummary() {
        var clerk = mock(OpsAccess.class);
        var batch = new PickupReceivingInbox.Batch(target, parcel.shipmentId(), randomUUID(), now, 1, 1);
        var item = new PickupReceivingInbox.Parcel(parcel, scanId, now);
        when(station.pendingPickups(clerk, site, null, 1)).thenReturn(new PickupReceivingInbox.Page(List.of(batch), proof));
        when(station.pickupDetail(clerk, site, proof)).thenReturn(new PickupReceivingInbox.Detail(batch, List.of(item), true));
        var id = randomUUID();
        when(station.pickupReceipt(clerk, site, proof)).thenReturn(
                new PickupReceivingInbox.ReceiptSummary(id, proof, parcel.shipmentId(), 2, now, 1));
        var page = port.pending(clerk, site, null, 1);
        var detail = port.detail(clerk, site, proof);
        assertEquals(proof, page.nextAfter());
        assertEquals(selected, page.items().getFirst().selection());
        assertEquals(page.items().getFirst(), detail.batch());
        assertTrue(detail.canConfirm());
        assertEquals(List.of(new Item(parcel.parcelId(), scanId, now)), detail.parcels());
        assertFalse(detail.toString().contains(actor.toString()));
        assertEquals(new Receipt(id, proof, parcel.shipmentId(), 2, now, 1), port.receipt(clerk, site, proof));
        verifyNoInteractions(orders, handling);
    }

    @Test void scanBindsTheAdmittedActorAndNeverPassesTrackingToTheScanPath() {
        var clerk = mock(Write.class);
        when(clerk.accountId()).thenReturn(actor);
        var command = new PickupReceivingCommands.Scan(key, target, parcel, "ABC");
        var saved = new PickupReceivingRecovery.Scanned(key, target, scanId, parcel, now);
        when(station.scanPickup(clerk, site, orders, clerk, clerk, command)).thenReturn(saved);
        assertEquals(new Scanned(scanId, parcel, now), port.scan(clerk, key, selected, parcel, "ABC"));
        assertThrows(IllegalArgumentException.class, () -> port.scan(clerk, key, selected, parcel, "  "));
        verify(station).scanPickup(clerk, site, orders, clerk, clerk, command);
        verifyNoMoreInteractions(station);
        verifyNoInteractions(handling);
    }

    @Test void confirmAndRecoveryReturnTheSameReceiptWithoutReissuingTracking() {
        var clerk = mock(Confirmation.class);
        when(clerk.accountId()).thenReturn(actor);
        var id = randomUUID();
        var receipt = mock(PickupInboundReconciliation.Receipt.class);
        var handoff = mock(PickupInboundReconciliation.Handoff.class);
        when(handoff.shipmentId()).thenReturn(parcel.shipmentId());
        when(receipt.id()).thenReturn(id);
        when(receipt.handoff()).thenReturn(handoff);
        when(receipt.confirmedAt()).thenReturn(now);
        when(receipt.items()).thenReturn(List.of(new PickupInboundReconciliation.ReceivedItem(scanId, parcel, 1, 2)));
        var event = new PickupReceivingRecovery.Tracking(randomUUID(), parcel.shipmentId(), "VN-A", actor, "TEST", now);
        var saved = new PickupReceivingRecovery.Confirmed(key, target, receipt, event);
        var command = new PickupReceivingCommands.Command(key, target, List.of(scanId));
        when(station.confirmPickup(clerk, site, orders, clerk, clerk, command, handling)).thenReturn(saved);
        when(station.recoverPickup(clerk, site, key, target)).thenReturn(saved);
        var expected = new Receipt(id, proof, parcel.shipmentId(), 2, now, 1);
        assertThrows(IllegalArgumentException.class, () -> port.confirm(clerk, key, selected, List.of(scanId, scanId)));
        assertEquals(expected, port.confirm(clerk, key, selected, List.of(scanId)));
        assertEquals(expected, port.recover(clerk, key, selected));
        verify(station).confirmPickup(clerk, site, orders, clerk, clerk, command, handling);
        verify(station).recoverPickup(clerk, site, key, target);
        verifyNoMoreInteractions(station);
        verifyNoInteractions(handling);
    }
}
