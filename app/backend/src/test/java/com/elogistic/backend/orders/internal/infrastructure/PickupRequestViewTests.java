package com.elogistic.backend.orders.internal.infrastructure;

import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class PickupRequestViewTests {
    private final Object physical = new Object();
    private final Booking booking = new Booking(ref(), randomUUID(), randomUUID());
    private final Binding first = new Binding(randomUUID(), booking.shipmentId());
    private final Binding second = new Binding(randomUUID(), booking.shipmentId());
    private final String code = PilotLabelRenderer.barcode(first.parcelId());
    private final Slot slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(60), ZoneId.of("UTC"));
    private final Snapshot snapshot = new Snapshot(ref(), booking, ref(), ref(), slot, List.of(first, second));
    private final Current current = new Current(snapshot, booking, List.of(second, first));
    private boolean revoked, stale;

    private static Ref ref() { return new Ref(randomUUID(), 1); }
    private void checkSource() { if (stale) throw new IllegalStateException("STALE"); }
    private Access access(Purpose expected) {
        return (resource, purpose, request, station) -> {
            assertSame(physical, resource);
            assertEquals(expected, purpose);
            assertEquals(snapshot.request(), request);
            assertEquals(snapshot.station().id(), station);
            if (revoked) throw new SecurityException();
        };
    }

    @Test void verifiedCollectionMatchesBothOriginalLabelsBeforeCustody() {
        var p = Purpose.COLLECTION;
        var result = PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            view.requireCollectionScan(physical, first, code);
            view.requireCollectionScan(physical, second, PilotLabelRenderer.barcode(second.parcelId()));
            return view.result();
        });
        assertSame(current, result);
    }

    @Test void rejectsForeignShipmentSubstitutionAndNonCanonicalBarcodesUniformly() {
        var p = Purpose.COLLECTION;
        PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            for (var wrong : List.of(second, new Binding(first.parcelId(), randomUUID()),
                    new Binding(randomUUID(), booking.shipmentId()))) {
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireCollectionScan(physical, wrong, code)).getMessage());
            }
            for (String wrong : new String[]{null, "", code + " ", code.substring(5), "apt-" + code})
                assertEquals("PICKUP_SCAN_MISMATCH", assertThrows(IllegalArgumentException.class,
                        () -> view.requireCollectionScan(physical, first, wrong)).getMessage());
            return null;
        });
    }

    @Test void assignmentReceivingAndOlderViewsDoNotGrantScanAuthority() {
        for (var p : List.of(Purpose.RECEIVING, Purpose.ASSIGNMENT))
            PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                assertThrows(IllegalStateException.class, () -> view.requireCollectionScan(physical, first, code));
                return null;
            });
        View old = new View() {
            public Result result() { return current; }
            public void requireCurrent(Object resource) { assertSame(physical, resource); }
        };
        assertThrows(IllegalStateException.class, () -> old.requireCollectionScan(physical, first, code));
    }

    @Test void onlyOriginalResourceThreadAndCallbackCanCheckALabel() {
        var p = Purpose.COLLECTION;
        View leaked = PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
            assertThrows(IllegalStateException.class, () -> view.requireCollectionScan(new Object(), first, code));
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,
                    () -> view.requireCollectionScan(physical, first, code))).join();
            return view;
        });
        assertThrows(IllegalStateException.class, () -> leaked.requireCollectionScan(physical, first, code));
        assertThrows(IllegalStateException.class, leaked::result);
    }

    @Test void lateRevocationAndChangedSourceAbortAndCloseTheView() {
        var p = Purpose.COLLECTION;
        var leaked = new AtomicReference<View>();
        assertThrows(SecurityException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    leaked.set(view);
                    revoked = true;
                    view.requireCollectionScan(physical, first, code);
                    return null;
                }));
        revoked = false;
        assertThrows(IllegalStateException.class, leaked.get()::result);
        assertThrows(IllegalStateException.class, () ->
                PickupRequestView.project(physical, access(p), p, current, this::checkSource, view -> {
                    view.requireCollectionScan(physical, first, code);
                    stale = true;
                    return true;
                }));
    }
}
