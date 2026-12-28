package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.util.*;

/** Operator-authored Pickup capacity. No default calendar or derived grant. */
public interface PickupCourierSchedule {
    record Shift(UUID courier, Ref station, Slot slot, int capacity, List<Ref> sharedSlots) {
        public Shift {
            if (courier == null || courier.equals(new UUID(0, 0)) || station == null || slot == null || capacity < 1)
                throw new IllegalArgumentException("PICKUP_SHIFT_INVALID");
            sharedSlots = List.copyOf(sharedSlots);
            var ids = new HashSet<UUID>();
            ids.add(slot.ref().id());
            for (var ref : sharedSlots)
                if (!ids.add(ref.id())) throw new IllegalArgumentException("PICKUP_SHIFT_DUPLICATE_SLOT");
        }

        /** Equal times alone never authorize a service. Each published slot revision is explicit. */
        public boolean covers(Ref site, Slot requested) {
            return station.equals(site) && (slot.equals(requested)
                    || sharedSlots.contains(requested.ref()) && slot.start().equals(requested.start())
                    && slot.end().equals(requested.end()) && slot.zone().equals(requested.zone()));
        }
    }

    record Roster(String environment, long version, List<Shift> shifts) {
        public Roster {
            if (!("LOCAL".equals(environment) || "TEST".equals(environment)) || version < 1)
                throw new IllegalArgumentException("PICKUP_ROSTER_INVALID");
            shifts = List.copyOf(shifts);
            var last = new HashMap<UUID, Slot>();
            for (var shift : shifts.stream().sorted(Comparator.comparing(s -> s.slot().start())).toList()) {
                var previous = last.put(shift.courier(), shift.slot());
                if (previous != null && shift.slot().start().isBefore(previous.end()))
                    throw new IllegalArgumentException("PICKUP_SHIFT_OVERLAP");
            }
        }
    }

    record Work(Ref request, Ref station) {
        public Work { Objects.requireNonNull(request); Objects.requireNonNull(station); }
    }

    /** Default OFF. The configuration owner must retain the exact version through commit. */
    default Optional<Roster> currentRoster() { return Optional.empty(); }

}
