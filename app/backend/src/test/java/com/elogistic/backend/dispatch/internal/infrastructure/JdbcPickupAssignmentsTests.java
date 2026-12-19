package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.*;
import com.elogistic.backend.dispatch.api.PickupAssignmentCommands.Replacement;
import org.springframework.mock.env.MockEnvironment;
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

    @Test void replacementBindsPriorIdVersionAndReasonWithoutLoggingTheReason() {
        var old = ref();
        var change = new Replacement(old, "Roster updated");
        var target = new Choice(actor, station.id(), courier, original, change);
        var digest = JdbcPickupAssignments.fingerprint("TEST", target);
        assertFalse(target.toString().contains(change.reason()));
        assertFalse(Arrays.equals(digest, fingerprint(original)));
        for (var different : List.of(new Replacement(next(old), change.reason()), new Replacement(ref(), change.reason()),
                new Replacement(old, "Another reason")))
            assertFalse(Arrays.equals(digest, JdbcPickupAssignments.fingerprint("TEST",
                    new Choice(actor, station.id(), courier, original, different))));
        for (var reason : List.of("", " ", " test", "test ", "test\nend", "a".repeat(251), "\ud800"))
            assertThrows(IllegalArgumentException.class, () -> new Replacement(old, reason));
        assertThrows(IllegalArgumentException.class, () -> new Replacement(new Ref(old.id(), 9007199254740991L), "Next"));
    }

    @Test void operatorRosterIsExplicitStrictEnvironmentBoundAndRedactsInvalidInputs() {
        var env = new MockEnvironment();
        String key = "shipping.pilot.pickup-courier-roster-";
        var roster = new Roster("TEST", 3, List.of(new Shift(courier, station, slot, 2)));
        var document = PickupReceivingHistory.JSON.writeValueAsString(roster);
        env.setActiveProfiles("customer", "identity", "postgres");
        env.setProperty("customer.rollout", "SANDBOX");
        env.setProperty("shipping.pilot.environment", "TEST");
        env.setProperty(key + "json", document);
        assertTrue(JdbcPickupCourierSchedule.operatorRoster(env).isEmpty());
        env.setProperty(key + "enabled", "true");
        assertEquals(roster, JdbcPickupCourierSchedule.operatorRoster(env).orElseThrow());
        for (var bad : List.of("{}", document + document, "{\"extra\":true," + document.substring(1),
                "{\"version\":1," + document.substring(1), document.replace("\"capacity\":2", "\"capacity\":1.5"))) {
            env.setProperty(key + "json", bad);
            var failure = assertThrows(IllegalStateException.class, () -> JdbcPickupCourierSchedule.operatorRoster(env));
            assertEquals("PICKUP_SCHEDULE_UNAVAILABLE", failure.getMessage());
            assertNull(failure.getCause());
        }
        env.setProperty(key + "json", document);
        env.setProperty("shipping.pilot.environment", "LOCAL");
        assertThrows(IllegalStateException.class, () -> JdbcPickupCourierSchedule.operatorRoster(env));
        env.setProperty("shipping.pilot.environment", "TEST");
        env.addActiveProfile("production");
        assertThrows(IllegalStateException.class, () -> JdbcPickupCourierSchedule.operatorRoster(env));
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
