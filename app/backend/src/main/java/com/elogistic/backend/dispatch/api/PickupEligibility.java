package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.List;

/** Owner evidence for new work. Each issuer retains private rechecks until commit. */
public interface PickupEligibility extends PickupCourierSchedule {
    record Coverage(Ref request, Ref decision, Slot slot, List<Ref> activeStations) {
        public Coverage { activeStations = List.copyOf(activeStations); }
    }

    boolean verifiedNonCodPickup(Object resource, Snapshot selected);
    Coverage currentCoverage(Object resource, Snapshot selected);
}
