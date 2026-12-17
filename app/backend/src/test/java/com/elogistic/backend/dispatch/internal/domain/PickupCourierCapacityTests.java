package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupCourierCapacity.available;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupCourierCapacityTests {
    private final UUID courier = randomUUID();
    private final Ref station = ref();
    private final Slot slot = window(60, 120);
    private final Work first = new Work(ref(), station), next = new Work(ref(), station);
    private final Shift shift = new Shift(courier, station, slot, 2);
    private final Roster roster = new Roster("TEST", 2, List.of(shift));

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Slot window(int from, int to) {
        return new Slot(ref(), Instant.EPOCH.plusSeconds(from), Instant.EPOCH.plusSeconds(to), ZoneOffset.UTC);
    }

    @Test void finalPlaceIsAvailableOnlyBeforeTheSecondAssignmentIsRecorded() {
        assertEquals(courier, available("TEST", roster, courier, next, slot, Set.of(first), Map.of(first, slot)).courierId());
        var used = Map.of(first, slot, next, slot);
        var rejected = assertThrows(IllegalStateException.class, () -> available("TEST", roster, courier,
                new Work(ref(), station), slot, used.keySet(), used));
        assertEquals("PICKUP_COURIER_UNAVAILABLE", rejected.getMessage());
    }

    @Test void refusesMissingAndForeignRosterOrChangedStationSlotOrActor() {
        for (var other : List.of(new Roster("LOCAL", 2, List.of(shift)), new Roster("TEST", 1, List.of()),
                new Roster("TEST", 1, List.of(new Shift(randomUUID(), station, slot, 1))),
                new Roster("TEST", 1, List.of(new Shift(courier, new Ref(station.id(), 2), slot, 1))),
                new Roster("TEST", 1, List.of(new Shift(courier, station, window(60, 120), 1))))) {
            assertThrows(IllegalStateException.class, () -> available("TEST", other, courier, next, slot, Set.of(), Map.of()));
        }
        assertThrows(IllegalStateException.class, () -> available("TEST", null, courier, next, slot, Set.of(), Map.of()));
    }

    @Test void onlyAdjacentShiftsOrDifferentCouriersCanShareTheBoundary() {
        var adjacent = new Shift(courier, station, window(120, 180), 1);
        var parallel = new Shift(randomUUID(), station, slot, 1);
        assertDoesNotThrow(() -> new Roster("TEST", 2, List.of(adjacent, parallel, shift)));
        for (var conflict : List.of(shift, new Shift(courier, ref(), window(119, 180), 3),
                new Shift(courier, station, window(59, 61), 1))) {
            assertThrows(IllegalArgumentException.class, () -> new Roster("TEST", 2, List.of(conflict, shift)));
        }
        assertThrows(IllegalArgumentException.class, () -> new Roster("PRODUCTION", 1, List.of(shift)));
        assertThrows(IllegalArgumentException.class, () -> new Roster("TEST", 0, List.of(shift)));
        assertThrows(IllegalArgumentException.class, () -> new Shift(courier, station, slot, 0));
    }

    @Test void immutablePriorWorkCannotBeHiddenReassignedOrCountedAsAnEmptySchedule() {
        var stale = new Work(new Ref(next.request().id(), 2), station);
        var otherSite = new Work(ref(), ref());
        assertThrows(IllegalStateException.class, () -> available("TEST", roster, courier, next, slot, Set.of(first), Map.of()));
        assertThrows(IllegalStateException.class, () -> available("TEST", roster, courier, next, slot, Set.of(), Map.of(first, slot)));
        for (var used : List.of(Map.of(stale, slot), Map.of(otherSite, slot), Map.of(first, window(100, 130)),
                Map.of(first, new Slot(slot.ref(), Instant.EPOCH, slot.start(), slot.zone())))) {
            assertThrows(IllegalStateException.class, () -> available("TEST", roster, courier, next, slot, used.keySet(), used));
        }
    }

    @Test void workOutsideTheIntervalDoesNotConsumeItsCapacity() {
        var other = new Work(ref(), ref());
        var prior = Map.of(first, window(1, 60), other, window(120, 180));
        var one = new Roster("TEST", 1, List.of(new Shift(courier, station, slot, 1)));
        assertEquals(slot, available("TEST", one, courier, next, slot, prior.keySet(), prior).slot());
    }
}
