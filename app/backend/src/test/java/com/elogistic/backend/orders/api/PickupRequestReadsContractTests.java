package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupRequestReadsContractTests {
    private final Ref request = ref(), coverage = ref(), station = ref();
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Binding a = parcel(), b = parcel();
    private final Instant start = Instant.parse("2026-12-16T01:00:00Z");
    private final Slot slot = new Slot(ref(), start, start.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));

    @Test void immutableLoadMatchesReceiptInEitherOrder() {
        var input = new ArrayList<>(List.of(a, b));
        var snapshot = load(input);
        input.clear();
        assertEquals(snapshot, new Current(snapshot, booking, List.of(b, a)).snapshot());
        assertEquals(load(List.of(b, a)), snapshot);
        assertThrows(UnsupportedOperationException.class, () -> snapshot.parcels().clear());
    }

    @Test void truncatedOrSubstitutedShipmentCannotProveCompleteness() {
        var snapshot = load(List.of(a, b));
        for (var other : List.of(List.of(a), List.of(a, parcel()), List.of(a, b, parcel()), List.of(a, a))) {
            assertThrows(IllegalArgumentException.class, () -> new Current(snapshot, booking, other));
        }
    }

    @Test void receiptMustMatchPreparationVersionQuoteAndShipment() {
        var snapshot = load(List.of(a, b));
        for (var other : List.of(new Booking(ref(), booking.quoteId(), booking.shipmentId()),
                new Booking(next(booking.preparation()), booking.quoteId(), booking.shipmentId()),
                new Booking(booking.preparation(), randomUUID(), booking.shipmentId()),
                new Booking(booking.preparation(), booking.quoteId(), randomUUID()))) {
            assertThrows(IllegalArgumentException.class, () -> new Current(snapshot, other, List.of(a, b)));
        }
    }

    @Test void invalidOrForeignBindingsAreRejectedBeforeProjection() {
        assertThrows(IllegalArgumentException.class, () -> load(List.of()));
        assertThrows(IllegalArgumentException.class, () -> load(List.of(a, a)));
        assertThrows(IllegalArgumentException.class, () -> load(List.of(a, new Binding(b.parcelId(), randomUUID()))));
        assertThrows(IllegalArgumentException.class, () -> load(List.of(new Binding(null, booking.shipmentId()))));
        assertThrows(IllegalArgumentException.class, () -> load(List.of(new Binding(new UUID(0, 0), booking.shipmentId()))));
    }

    @Test void currentSelectionIncludesEveryDecisionVersion() {
        var items = List.of(a, b);
        var snapshot = load(items);
        assertNotEquals(snapshot, new Snapshot(next(request), booking, coverage, station, slot, items));
        assertNotEquals(snapshot, new Snapshot(request, booking, next(coverage), station, slot, items));
        assertNotEquals(snapshot, new Snapshot(request, booking, coverage, next(station), slot, items));
        var later = new Slot(next(slot.ref()), start, slot.end(), slot.zone());
        assertNotEquals(snapshot, new Snapshot(request, booking, coverage, station, later, items));
    }

    @Test void slotRequiresZoneAndStrictlyIncreasingInstants() {
        assertThrows(NullPointerException.class, () -> new Slot(ref(), start, slot.end(), null));
        assertThrows(IllegalArgumentException.class, () -> new Slot(ref(), start, start, slot.zone()));
        assertThrows(IllegalArgumentException.class, () -> new Slot(ref(), slot.end(), start, slot.zone()));
    }

    @Test void versionedReferencesCannotBeAbsentOrZero() {
        assertThrows(IllegalArgumentException.class, () -> new Ref(new UUID(0, 0), 1));
        assertThrows(IllegalArgumentException.class, () -> new Ref(randomUUID(), 0));
        assertThrows(IllegalArgumentException.class, () -> new Booking(ref(), null, randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> new Booking(ref(), randomUUID(), null));
        assertThrows(NullPointerException.class, () -> new Snapshot(request, booking, coverage, null, slot, List.of(a)));
    }

    @Test void missingSourceCannotMasqueradeAsCancellationOrCurrentRequest() {
        assertThrows(NullPointerException.class, () -> new Current(null, booking, List.of(a)));
        assertThrows(NullPointerException.class, () -> new Cancelled(null));
        var snapshot = load(List.of(a, b));
        assertThrows(IllegalArgumentException.class, () -> new Current(snapshot, null, List.of(a, b)));
        assertThrows(NullPointerException.class, () -> new Current(snapshot, booking, null));
        Result cancelled = new Cancelled(next(request));
        assertEquals(next(request), assertInstanceOf(Cancelled.class, cancelled).request());
        assertNotEquals(Unavailable.SOURCE_UNAVAILABLE, cancelled);
    }

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private static Ref next(Ref ref) { return new Ref(ref.id(), ref.version() + 1); }
    private Binding parcel() { return new Binding(randomUUID(), booking.shipmentId()); }
    private Snapshot load(List<Binding> items) { return new Snapshot(request, booking, coverage, station, slot, items); }
}
