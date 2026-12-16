package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.PickupStationReceiving;
import com.elogistic.backend.dispatch.internal.application.PickupAssignmentReads.Target;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingCommands;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingInbox;
import com.elogistic.backend.dispatch.internal.application.PickupReceivingRecovery;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PilotHandling;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Map existing scoped reads, commands and recovery to the Workflow port. Keep hashes and event tuples private. */
public final class JdbcPickupStationReceiving implements PickupStationReceiving {
    private final JdbcStationReceivingScope station;
    private final PickupRequestReads orders;
    private final PilotHandling handling;

    public JdbcPickupStationReceiving(JdbcStationReceivingScope station, PickupRequestReads orders, PilotHandling handling) {
        this.station = Objects.requireNonNull(station);
        this.orders = Objects.requireNonNull(orders);
        this.handling = Objects.requireNonNull(handling);
    }

    @Override public Page pending(OpsAccess clerk, UUID site, UUID after, int limit) {
        var page = station.pendingPickups(clerk, site, after, limit);
        return new Page(page.items().stream().map(JdbcPickupStationReceiving::batch).toList(), page.nextAfter());
    }

    @Override public Detail detail(OpsAccess clerk, UUID site, UUID proofId) {
        var detail = station.pickupDetail(clerk, site, proofId);
        return new Detail(batch(detail.batch()), detail.parcels().stream()
                .map(p -> new Item(p.parcel().parcelId(), p.scanId(), p.observedAt())).toList(), detail.canConfirm());
    }

    @Override public Receipt receipt(OpsAccess clerk, UUID site, UUID proofId) {
        var r = station.pickupReceipt(clerk, site, proofId);
        return new Receipt(r.receiptId(), r.proofId(), r.shipmentId(), r.stationVersion(), r.confirmedAt(), r.parcelCount());
    }

    @Override public Scanned scan(Write clerk, UUID key, Selection selected, Binding parcel, String barcode) {
        var command = new PickupReceivingCommands.Scan(key, target(clerk, selected), parcel, barcode);
        return scanned(station.scanPickup(clerk, selected.station().id(), orders, clerk, clerk, command));
    }

    @Override public Receipt confirm(Confirmation clerk, UUID key, Selection selected, List<UUID> scanIds) {
        var command = new PickupReceivingCommands.Command(key, target(clerk, selected), scanIds);
        return received(station.confirmPickup(clerk, selected.station().id(), orders, clerk, clerk, command, handling));
    }

    @Override public Result recover(OpsAccess clerk, UUID key, Selection selected) {
        var original = target(clerk, selected);
        return switch (station.recoverPickup(clerk, selected.station().id(), key, original)) {
            case PickupReceivingRecovery.Scanned scan -> scanned(scan);
            case PickupReceivingRecovery.Confirmed confirm -> received(confirm);
        };
    }

    private static Batch batch(PickupReceivingInbox.Batch row) {
        var t = row.target();
        var selection = new Selection(t.station(), t.request(), t.assignment(), t.attempt(), t.proofId());
        return new Batch(selection, row.shipmentId(), row.courierId(), row.recordedAt(), row.expected(), row.scanned());
    }

    private static Target target(OpsAccess clerk, Selection s) {
        if (s == null) throw new IllegalArgumentException("PICKUP_SELECTION_INVALID");
        return new Target(clerk.accountId(), s.station(), s.request(), s.assignment(), s.attempt(), s.proofId());
    }

    private static Scanned scanned(PickupReceivingRecovery.Scanned s) {
        return new Scanned(s.scanId(), s.parcel(), s.observedAt());
    }

    private static Receipt received(PickupReceivingRecovery.Confirmed confirmation) {
        var r = confirmation.receipt();
        var t = confirmation.target();
        return new Receipt(r.id(), t.proofId(), r.handoff().shipmentId(), t.station().version(),
                r.confirmedAt(), r.items().size());
    }
}
