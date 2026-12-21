package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupStationCommands.Load;
import com.elogistic.backend.dispatch.api.CourierPickupReads.Detail;
import com.elogistic.backend.dispatch.api.CourierPickupReads.Parcel;
import com.elogistic.backend.dispatch.api.CourierPickupReads.Summary;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTask.Candidate;
import com.elogistic.backend.dispatch.internal.infrastructure.JdbcPickupTask.Locator;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class JdbcPickupStationCommandsTests {
    private final Object resource = new Object();
    private final UUID courier = randomUUID(), dispatcher = randomUUID(), shipment = randomUUID();
    private final Ref station = ref(), assignment = ref(), request = ref();
    private final Booking booking = new Booking(ref(), randomUUID(), shipment);
    private final List<Binding> parcels = List.of(new Binding(randomUUID(), shipment), new Binding(randomUUID(), shipment));
    private final Current first = current(request, station, booking, parcels);
    private final Ref revision = next(request), site = next(station);
    private final Current selected = current(revision, site, booking, parcels);
    private final Snapshot locked = selected.snapshot();
    private final Parcel left = new Parcel(parcels.getFirst().parcelId(), randomUUID());
    private final Parcel right = new Parcel(parcels.getLast().parcelId(), null);

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref input) { return new Ref(input.id(), input.version() + 1); }
    private static Current current(Ref id, Ref station, Booking booking, List<Binding> items) {
        var start = Instant.EPOCH.plusSeconds(3600 * id.version());
        var slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
        return new Current(new Snapshot(id, booking, ref(), station, slot, items), booking, items);
    }

    private final class Source implements View {
        Result value = selected;
        Current anchor = first;
        int reads;
        boolean revoke;

        public void requireCurrent(Object physical) {
            if (physical != resource || revoke && reads > 0) throw new ScopeChanged();
        }
        public Result result() { return value; }
        public Current originalBooking(Object physical) { requireCurrent(physical); reads++; return anchor; }
        Load resolve() { return Load.resolve(this, resource, site, revision); }
    }

    @Test void listVerifiesLookaheadButOnlyReturnsAuthorizedPageAndCursor() {
        var rows = java.util.stream.IntStream.rangeClosed(1, 51)
                .mapToObj(i -> new Candidate(new Ref(new UUID(0, i), 1), site)).toList();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var page = JdbcPickupTask.project(rows, null, 50, row -> {
            calls.incrementAndGet();
            return new Summary(row.assignment(), site.id(), locked.slot(), 2);
        });
        assertEquals(51, calls.get());
        assertEquals(50, page.items().size());
        assertEquals(rows.get(49).assignment().id(), page.nextAfter());
        var end = JdbcPickupTask.project(List.of(rows.getLast()), page.nextAfter(), 50,
                row -> new Summary(row.assignment(), site.id(), locked.slot(), 2));
        assertNull(end.nextAfter());
        assertEquals(1, end.items().size());
        assertTrue(JdbcPickupTask.project(List.of(), null, 1, row -> fail()).items().isEmpty());
    }

    @Test void listCannotSkipForeignOrInvalidRowsIncludingTheLookahead() {
        var first = new Candidate(new Ref(new UUID(0, 1), 1), site);
        var last = new Candidate(new Ref(new UUID(0, 2), 1), site);
        var rows = List.of(first,last);
        var valid = new Summary(first.assignment(), site.id(), locked.slot(), 2);
        assertThrows(ScopeChanged.class, () -> JdbcPickupTask.project(rows, null, 1, row -> valid));
        assertThrows(ScopeChanged.class, () -> JdbcPickupTask.project(rows, null, 1,
                row -> row == first ? valid : new Summary(last.assignment(), randomUUID(), locked.slot(), 2)));
        assertThrows(IllegalStateException.class, () -> JdbcPickupTask.project(List.of(first,first), null, 1, row -> valid));
        assertThrows(IllegalStateException.class, () -> JdbcPickupTask.project(List.of(first), first.assignment().id(),
                1, row -> valid));
    }

    @Test void rescheduledActionRetainsFirstBookingButUsesCurrentStationAndSlot() {
        var source = new Source();
        var result = source.resolve();
        assertSame(first, result.first());
        assertSame(selected, result.selected());
        assertNotEquals(first.snapshot().slot(), result.selected().snapshot().slot());
        assertEquals(site, result.selected().snapshot().station());
        assertEquals(1, source.reads);
    }

    @Test void wrongRevisionStationCancellationOrUnavailableNeverReadsTheHistoryAnchor() {
        var source = new Source();
        assertThrows(ScopeChanged.class, () -> Load.resolve(source, resource, station, revision));
        assertThrows(ScopeChanged.class, () -> Load.resolve(source, resource, site, request));
        for (var state : List.of(new Cancelled(revision), Unavailable.STALE, Unavailable.SOURCE_UNAVAILABLE)) {
            source.value = state;
            assertThrows(ScopeChanged.class, source::resolve);
        }
        assertEquals(0, source.reads);
    }

    @Test void substitutedAnchorOrLateRevocationCannotIssueAnAssignment() {
        var source = new Source();
        for (var anchor : List.of(selected, current(ref(), station, booking, parcels),
                current(request, ref(), booking, parcels), current(request, station, booking, List.of(parcels.getFirst())),
                current(request, station, new Booking(ref(), randomUUID(), shipment), parcels))) {
            source.anchor = anchor;
            assertThrows(ScopeChanged.class, source::resolve);
        }
        source.anchor = first;
        source.revoke = true;
        assertThrows(ScopeChanged.class, source::resolve);
    }

    private Locator locator(UUID actor, Ref target) {
        byte[] digest = JdbcPickupAssignments.fingerprint("TEST", new Choice(dispatcher, site.id(), courier, locked));
        return new Locator(actor, dispatcher, target, revision, site, shipment, HexFormat.of().formatHex(digest));
    }

    @Test void assignmentBindsCurrentCourierEnvironmentVersionAndCompleteSelection() {
        var locator = locator(courier, assignment);
        locator.require(courier, assignment, locator(courier, assignment));
        locator.requireLoad("TEST", locked);
        assertThrows(ScopeChanged.class, () -> locator.require(randomUUID(), assignment, locator));
        assertThrows(ScopeChanged.class, () -> locator.require(courier, next(assignment), locator));
        assertThrows(ScopeChanged.class, () -> locator.require(courier, assignment, locator(randomUUID(), assignment)));
        assertThrows(ScopeChanged.class, () -> locator.requireLoad("LOCAL", locked));
        assertThrows(ScopeChanged.class, () -> locator.requireLoad("TEST", first.snapshot()));
        var forged = new Snapshot(revision, booking, locked.coverage(), site, locked.slot(), List.of(parcels.getFirst()));
        assertThrows(ScopeChanged.class, () -> locator.requireLoad("TEST", forged));
    }

    @Test void detailRequiresTheExactSetAndUniqueCommittedScanIds() {
        var result = JdbcPickupTask.exact(locked, List.of(left, right));
        assertEquals(result, JdbcPickupTask.exact(locked, List.of(right, left)));
        assertTrue(result.containsAll(List.of(left, right)));
        for (var rows : List.of(List.of(left), List.of(left, left), List.of(left, new Parcel(randomUUID(), null)),
                List.of(left, new Parcel(right.parcelId(), left.scanId())), List.<Parcel>of()))
            assertThrows(ScopeChanged.class, () -> JdbcPickupTask.exact(locked, rows));
    }

    @Test void addressNeverAppearsInDiagnosticRepresentations() {
        var address = new PickupAddress("Example", "Ward", "Province");
        var detail = new Detail(assignment, site.id(), shipment, locked.slot(), List.of(left, right), address);
        assertEquals("PickupDetail[redacted]", detail.toString());
        assertEquals("PickupLocator[redacted]", locator(courier, assignment).toString());
        assertThrows(NullPointerException.class, () ->
                new Detail(assignment, site.id(), shipment, locked.slot(), List.of(left, right), null));
    }
}
