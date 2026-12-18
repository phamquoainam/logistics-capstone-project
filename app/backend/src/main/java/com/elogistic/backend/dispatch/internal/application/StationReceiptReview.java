package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.LinehaulReroutes.HolderKind;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Received;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Selection;
import com.elogistic.backend.dispatch.internal.application.ReturnHandoverReview.Possession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compare locked facts only. This is not a provider, an authorization or proof of delivery to the sender. */
final class StationReceiptReview {
    private StationReceiptReview() {}

    record Observation(Received receipt, Possession current) {}

    static List<Received> match(Selection selection, List<Observation> observations) {
        if (selection == null || observations == null || observations.size() != selection.parcels().size())
            throw unavailable();
        var byParcel = new HashMap<UUID, Received>();
        var byReceipt = new HashMap<UUID, Received>();
        var byMovement = new HashMap<UUID, Received>();
        var byDesignation = new HashMap<UUID, Received>();
        for (var observation : observations) {
            if (observation == null || observation.receipt() == null || observation.current() == null)
                throw unavailable();
            var row = observation.receipt();
            var held = observation.current();
            if (!selection.shipmentId().equals(row.parcel().shipmentId())
                    || byParcel.putIfAbsent(row.parcel().parcelId(), row) != null
                    || held.kind() != HolderKind.SITE || !held.holderId().equals(row.station().id())
                    || !held.parcel().binding().equals(row.parcel()) || held.parcel().custodyVersion() != row.custodyVersion()
                    || !held.movementId().equals(row.movementId())) throw unavailable();
            consistent(byReceipt, row.receiptId(), row);
            consistent(byMovement, row.movementId(), row);
            consistent(byDesignation, row.designation().id(), row);
        }
        return selection.parcels().stream().map(expected -> {
            var row = byParcel.get(expected.parcelId());
            if (row == null || !expected.designation().equals(row.designation())) throw unavailable();
            return row;
        }).toList();
    }

    private static void consistent(Map<UUID, Received> groups, UUID key, Received row) {
        var first = groups.putIfAbsent(key, row);
        if (first != null && (!first.receiptId().equals(row.receiptId()) || !first.station().equals(row.station())
                || !first.designation().equals(row.designation()) || !first.movementId().equals(row.movementId())
                || !first.confirmedAt().equals(row.confirmedAt()))) throw unavailable();
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("STATION_RECEIPT_UNAVAILABLE"); }
}
