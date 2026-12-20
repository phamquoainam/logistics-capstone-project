package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Availability;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.util.*;

/** Counts requests, including completed and failed assignments. No inference from user or Site flags. */
public final class PickupCourierCapacity {
    private PickupCourierCapacity() {}

    public static Availability available(String environment, Roster roster, UUID courier, Work target, Slot slot,
                                         Set<Work> assigned, Map<Work,Slot> observed) {
        if (roster == null || !roster.environment().equals(environment) || courier == null || target == null
                || slot == null || assigned == null || observed == null || !assigned.equals(observed.keySet()))
            throw unavailable();
        var shift = roster.shifts().stream().filter(row -> row.courier().equals(courier)
                && row.station().equals(target.station()) && row.slot().equals(slot)).findFirst()
                .orElseThrow(PickupCourierCapacity::unavailable);
        int used = 0;
        var requests = new HashSet<UUID>();
        requests.add(target.request().id());
        for (var work : assigned) {
            var other = observed.get(work);
            if (other == null || !requests.add(work.request().id())) throw unavailable();
            if (other.ref().equals(slot.ref()) && !other.equals(slot)) throw unavailable();
            if (other.start().isBefore(slot.end()) && slot.start().isBefore(other.end())) {
                if (!other.equals(slot) || !work.station().equals(target.station())) throw unavailable();
                used++;
            }
        }
        if (used >= shift.capacity()) throw new IllegalStateException("PICKUP_COURIER_UNAVAILABLE");
        return new Availability(courier, target.station(), slot);
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("PICKUP_SCHEDULE_UNAVAILABLE");
    }
}
