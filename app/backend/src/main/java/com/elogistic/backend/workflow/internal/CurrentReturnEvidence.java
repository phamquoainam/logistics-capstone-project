package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.RequestedReturns;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Internal consumer for a pre-admitted T14 review. Never creates a decision or a physical receipt. */
public final class CurrentReturnEvidence {
    private CurrentReturnEvidence() {}

    public static <T> T review(Object resource, Revision action, RequestedReturns.Access access,
                               RequestedReturns orders, Function<UUID,StationHandbackReads> stationReads,
                               Function<List<StationHandbackReads.Received>,T> work) {
        return orders.withRequest(access,action,request -> {
            var locked = request.requireCurrent(resource);
            if (!action.equals(locked.action())) throw unavailable();
            var selected = new StationHandbackReads.Selection(action,locked.shipment(),locked.items().stream()
                    .map(p -> new StationHandbackReads.Expected(p.parcel(),p.designation())).toList());
            var provider = stationReads.apply(locked.station());
            if (provider == null) throw unavailable();
            return provider.withCurrent((physical, queried) -> {
                if (physical!=resource || !selected.equals(queried)
                        || !locked.equals(request.requireCurrent(physical))) throw unavailable();
            },selected,proof -> {
                var rows = List.copyOf(proof.requireCurrent(resource,selected));
                if (rows.size()!=selected.parcels().size()) throw unavailable();
                for (int i=0;i<rows.size();i++) {
                    var expected = selected.parcels().get(i);
                    var row = rows.get(i);
                    if (!expected.parcelId().equals(row.parcel().parcelId())
                            || !expected.designation().equals(row.designation())
                            || !locked.shipment().equals(row.parcel().shipmentId())
                            || !locked.station().equals(row.station().id())) throw unavailable();
                }
                var result = work.apply(rows);
                if (!rows.equals(proof.requireCurrent(resource,selected))) throw unavailable();
                return result;
            });
        });
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("RETURN_EVIDENCE_UNAVAILABLE"); }
}
