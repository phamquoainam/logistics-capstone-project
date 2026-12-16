package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcPickupAssignmentsTests {
    private final UUID actor = randomUUID(), courier = randomUUID(), shipment = randomUUID();
    private final Ref request = ref(), station = ref(), coverage = ref();
    private final Booking booking = new Booking(ref(), randomUUID(), shipment);
    private final Slot slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneOffset.UTC);
    private final List<Binding> parcels = List.of(new Binding(randomUUID(), shipment), new Binding(randomUUID(), shipment));
    private final Snapshot original = new Snapshot(request, booking, coverage, station, slot, parcels);

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref value) { return new Ref(value.id(), value.version() + 1); }
    private byte[] fingerprint(Snapshot value) {
        return JdbcPickupAssignments.fingerprint("TEST", new Choice(actor, value.station().id(), courier, value));
    }

    @Test void itemOrderIsCanonicalButMissingOrSubstitutedParcelsConflict() {
        byte[] expected = fingerprint(original);
        assertEquals(32, expected.length);
        assertArrayEquals(expected, fingerprint(new Snapshot(request, booking, coverage, station, slot, parcels.reversed())));
        for (var load : List.of(List.of(parcels.getFirst()), List.of(parcels.getLast(), new Binding(randomUUID(), shipment))))
            assertFalse(Arrays.equals(expected, fingerprint(new Snapshot(request, booking, coverage, station, slot, load))));
    }

    @Test void commandBindsDispatcherEnvironmentCourierAndEachSelectedRevision() {
        byte[] expected = fingerprint(original);
        for (var changed : List.of(new Choice(randomUUID(), station.id(), courier, original),
                new Choice(actor, station.id(), randomUUID(), original)))
            assertFalse(Arrays.equals(expected, JdbcPickupAssignments.fingerprint("TEST", changed)));
        assertFalse(Arrays.equals(expected, JdbcPickupAssignments.fingerprint("LOCAL",
                new Choice(actor, station.id(), courier, original))));
        var newSlot = new Slot(next(slot.ref()), slot.start(), slot.end(), slot.zone());
        var later = new Slot(slot.ref(), slot.start(), slot.end().plusNanos(1000), slot.zone());
        var preparation = new Booking(next(booking.preparation()), booking.quoteId(), shipment);
        for (var changed : List.of(new Snapshot(next(request), booking, coverage, station, slot, parcels),
                new Snapshot(request, preparation, coverage, station, slot, parcels),
                new Snapshot(request, booking, next(coverage), station, slot, parcels),
                new Snapshot(request, booking, coverage, next(station), slot, parcels),
                new Snapshot(request, booking, coverage, station, newSlot, parcels),
                new Snapshot(request, booking, coverage, station, later, parcels)))
            assertFalse(Arrays.equals(expected, fingerprint(changed)));
    }
}
