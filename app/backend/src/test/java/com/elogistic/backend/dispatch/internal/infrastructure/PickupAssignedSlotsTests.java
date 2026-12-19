package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Work;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupCourierSchedule.verifiedSlots;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupAssignedSlotsTests {
    private final UUID courier = randomUUID();
    private final Ref station = ref();
    private final Slot slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneOffset.UTC);
    private final Object tx = new Object();
    private final List<Work> prior = List.of(new Work(ref(), station), new Work(ref(), station));
    private final List<Ref> requests = prior.stream().map(Work::request).toList();
    private final List<AssignedSlot> slots = requests.stream().map(r -> new AssignedSlot(r, slot)).toList();
    private final PickupRequestReads orders = mock(PickupRequestReads.class);

    private static Ref ref() { return new Ref(randomUUID(), 1); }

    @Test void twoDifferentRequestsSharingTheSameSlotCountTwiceAndAccessExpires() {
        var escaped = new AtomicReference<AssignedLoadAccess>();
        when(orders.assignedSlots(any(), eq(courier), eq(station.id()), eq(requests))).thenAnswer(invocation -> {
            var gate = invocation.<AssignedLoadAccess>getArgument(0);
            escaped.set(gate);
            gate.requireComplete(tx, courier, station.id(), requests);
            gate.requireComplete(tx, courier, station.id(), requests);
            return slots;
        });
        var result = verifiedSlots(orders, tx, courier, station.id(), prior, () -> prior);
        assertEquals(Map.of(prior.getFirst(), slot, prior.getLast(), slot), result);
        assertThrows(IllegalStateException.class, () -> escaped.get().requireComplete(tx, courier, station.id(), requests));
    }

    @Test void evenEmptyWorkRequiresOwnerChecksAndChangedHistoryAborts() {
        assertThrows(IllegalStateException.class, () -> verifiedSlots(orders, tx, courier, station.id(), List.of(), List::of));
        when(orders.assignedSlots(any(), eq(courier), eq(station.id()), eq(List.of()))).thenAnswer(invocation -> {
            var gate = invocation.<AssignedLoadAccess>getArgument(0);
            gate.requireComplete(tx, courier, station.id(), List.of());
            gate.requireComplete(tx, courier, station.id(), List.of());
            return List.of();
        });
        assertEquals(Map.of(), verifiedSlots(orders, tx, courier, station.id(), List.of(), List::of));
        assertThrows(IllegalStateException.class, () -> verifiedSlots(orders, tx, courier, station.id(), List.of(), () -> prior));
    }

    @Test void wrongResourceActorSiteOrOrderCannotSupplyCapacity() {
        when(orders.assignedSlots(any(), eq(courier), eq(station.id()), eq(requests))).thenAnswer(invocation -> {
            var gate = invocation.<AssignedLoadAccess>getArgument(0);
            assertThrows(IllegalStateException.class, () -> gate.requireComplete(new Object(), courier, station.id(), requests));
            assertThrows(IllegalStateException.class, () -> gate.requireComplete(tx, randomUUID(), station.id(), requests));
            assertThrows(IllegalStateException.class, () -> gate.requireComplete(tx, courier, randomUUID(), requests));
            assertThrows(IllegalStateException.class, () -> gate.requireComplete(tx, courier, station.id(), requests.reversed()));
            gate.requireComplete(tx, courier, station.id(), requests);
            gate.requireComplete(tx, courier, station.id(), requests);
            return slots.reversed();
        });
        assertThrows(IllegalStateException.class, () -> verifiedSlots(orders, tx, courier, station.id(), prior, () -> prior));
    }
}
