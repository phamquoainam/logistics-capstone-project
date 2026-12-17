package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.PickupRequestReads.View;
import java.util.List;

/** Owner evidence for new work. Each issuer retains private rechecks until commit. */
public interface PickupEligibility extends PickupCourierSchedule {
    record Coverage(Ref request, Ref decision, Slot slot, List<Ref> activeStations) {
        public Coverage { activeStations = List.copyOf(activeStations); }
    }

    Coverage currentCoverage(Object resource, View orders, Snapshot selected);
}
