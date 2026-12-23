package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Result;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.HashSet;
import java.util.List;

/**
 * BC-176, comparison only. Both snapshots must be loaded by the owner after
 * independent Organization, Facility and staff authorization. This is neither
 * evidence of physical packing nor a Dispatch collection or Station receipt.
 */
final class PickupPreparationLabels {
    private PickupPreparationLabels() {}

    static List<Binding> match(Snapshot reviewed, Result reloaded, List<String> scanned) {
        if (!(reloaded instanceof Current current) || !current.snapshot().equals(reviewed))
            throw new IllegalStateException("PICKUP_PREPARATION_UNAVAILABLE");
        var expected = current.snapshot().parcels();
        if (scanned == null || scanned.size() != expected.size()) throw mismatch();
        var missing = new HashSet<String>();
        for (var item : expected) missing.add(PilotLabelRenderer.barcode(item.parcelId()));
        // Do not resolve arbitrary barcodes, normalize input, or expose which foreign label failed.
        for (var label : scanned) if (!missing.remove(label)) throw mismatch();
        if (!missing.isEmpty()) throw mismatch();
        return expected;
    }

    private static IllegalArgumentException mismatch() {
        return new IllegalArgumentException("PICKUP_PREPARATION_LABEL_MISMATCH");
    }
}
