package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupPoolReads.*;
import com.elogistic.backend.dispatch.internal.application.LockedPickupHistory.Evidence;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupPool.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcPickupPoolTests {
    private final Ref station = new Ref(randomUUID(), 2);
    private final Instant time = Instant.parse("2026-12-16T18:00:00Z");
    private final Slot slot = new Slot(new Ref(randomUUID(), 1), time, time.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
    private final Query query = new Query(station, null, null, 1);
    private PoolCandidate item(Ref site, long high) {
        var id = new UUID(high, 1);
        return new PoolCandidate(new Ref(id, 1), site, slot, 2, "TEST", new PoolCursor(time, id));
    }
    private Optional<Row> row(PoolCandidate item) {
        return Optional.of(new Row(item.request(), item.slot(), item.parcelCount(), new PoolArea("Locality", "Province")));
    }

    @Test void areaRequiresSameRequestResourceAndStationUntilViewCloses() {
        var id = randomUUID();
        var original = new Snapshot(new Ref(randomUUID(), 1), new Booking(station, randomUUID(), id),
                station, station, slot, List.of(new Binding(randomUUID(), id)));
        var resource = new Object();
        var changes = new ArrayList<String>();
        var access = new AreaAccess(resource, original, () -> changes.add("authority"), () -> changes.add("history"));
        var denied = com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class;
        assertThrows(denied, () -> access.requireOpenUnassigned(new Object(), original));
        assertThrows(denied, () -> access.requireOpenUnassigned(resource, new Snapshot(original.request(),
                original.booking(), station, station, slot, List.of(new Binding(randomUUID(), id)))));
        assertThrows(denied, () -> access.requireCurrent(resource, Purpose.COLLECTION, original.request(), station.id()));
        assertThrows(denied, () -> access.requireCurrent(resource, Purpose.ASSIGNMENT, original.request(), randomUUID()));
        assertThrows(denied, () -> access.requireCurrent(resource, Purpose.ASSIGNMENT, new Ref(original.request().id(), 2), station.id()));
        assertTrue(changes.isEmpty());
        access.requireOpenUnassigned(resource, original);
        assertEquals(List.of("authority","history","authority"), changes);
        access.active = false;
        assertThrows(denied, () -> access.requireOpenUnassigned(resource, original));
    }

    @Test void historyChangeOrRevocationInterruptsAreaDisclosure() {
        var id = randomUUID();
        var selected = new Snapshot(new Ref(randomUUID(), 1), new Booking(station, randomUUID(), id),
                station, station, slot, List.of(new Binding(randomUUID(), id)));
        var resource = new Object();
        var valid = new java.util.concurrent.atomic.AtomicBoolean(true);
        var permission = new AreaAccess(resource, selected, () -> {
            if (!valid.get()) throw new com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged();
        }, () -> valid.set(false));
        assertThrows(com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged.class,
                () -> permission.requireOpenUnassigned(resource, selected));
        var history = new AreaAccess(resource, selected, () -> {}, () -> { throw new IllegalStateException(); });
        assertThrows(IllegalStateException.class, () -> history.requireOpenUnassigned(resource, selected));
    }

    @Test void onlyVerifiedOriginalWithZeroAssignmentsIsOpen() {
        var id = randomUUID();
        var snapshot = new Snapshot(new Ref(randomUUID(), 1), new Booking(station, randomUUID(), id),
                station, station, slot, List.of(new Binding(randomUUID(), id)));
        assertTrue(open(new Evidence(snapshot, 0), snapshot));
        assertFalse(open(new Evidence(snapshot, 1), snapshot));
        assertFalse(open(new Evidence(snapshot, 2), snapshot));
        assertThrows(IllegalStateException.class, () -> open(null, snapshot));
        assertThrows(IllegalStateException.class, () -> open(new Evidence(null, 0), snapshot));
        assertThrows(IllegalStateException.class, () -> open(new Evidence(snapshot, -1), snapshot));
    }

    @Test void filteredPageStopsOnLastExaminedInPostgresUuidOrder() {
        var a = item(station, 1);
        var b = item(station, Long.MIN_VALUE);
        var c = item(station, -1);
        var page = window(query, new PoolBatch(List.of(a,b,c), false),
                it -> it == a ? Optional.empty() : row(it));
        assertEquals(List.of(row(b).orElseThrow()), page.items());
        assertEquals(b.cursor(), page.next());
        var next = window(new Query(station, null, page.next(), 1), new PoolBatch(List.of(c), false), this::row);
        assertEquals(List.of(row(c).orElseThrow()), next.items());
        assertNull(next.next());
    }

    @Test void stationDateUsesLocalDayAndEmptyWindowRetainsContinuation() {
        var a = item(station, 1);
        var b = item(new Ref(station.id(), 1), 2);
        var date = LocalDate.of(2026,12,16);
        var page = window(new Query(station, date, null, 1), new PoolBatch(List.of(a,b), true), it -> fail());
        assertTrue(page.items().isEmpty());
        assertEquals(b.cursor(), page.next());
        var later = window(new Query(station, date.plusDays(1), null, 1), new PoolBatch(List.of(a), false), this::row);
        assertEquals(1, later.items().size());
        assertNull(later.next());
    }

    @Test void missingMalformedOrReorderedBatchDoesNotBecomeEmptyWork() {
        var a = item(station, 1);
        var b = item(station, 2);
        assertThrows(IllegalStateException.class, () -> window(query, null, this::row));
        assertThrows(IllegalStateException.class, () -> window(query, new PoolBatch(List.of(), true), this::row));
        assertThrows(IllegalStateException.class, () -> window(query, new PoolBatch(List.of(a), false), it -> row(b)));
        assertThrows(IllegalStateException.class, () -> window(query, new PoolBatch(List.of(b,a), false), it -> Optional.empty()));
        assertThrows(IllegalStateException.class, () -> window(query, new PoolBatch(List.of(a,a), false), it -> Optional.empty()));
        assertThrows(IllegalStateException.class, () -> window(query, new PoolBatch(List.of(item(new Ref(randomUUID(),1),1)),false), this::row));
        assertThrows(IllegalStateException.class, () -> window(new Query(station,null,b.cursor(),1),
                new PoolBatch(List.of(a),false),this::row));
    }
}
