package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class FreshPickupBookingTests implements PickupAssignmentHistory, PickupAssignmentHistory.FreshBooking {
    private final Object resource = new Object();
    private final UUID operation = randomUUID();
    private final Booking receipt = new Booking(ref(), randomUUID(), randomUUID());
    private final Binding a = new Binding(randomUUID(), receipt.shipmentId());
    private final Binding b = new Binding(randomUUID(), receipt.shipmentId());
    private final Slot slot = new Slot(ref(), Instant.EPOCH, Instant.EPOCH.plusSeconds(3600), ZoneOffset.UTC);
    private final Snapshot snapshot = new Snapshot(ref(), receipt, ref(), ref(), slot, List.of(a, b));
    private final Current orders = new Current(snapshot, receipt, List.of(a, b));
    private final PickupSlotSelection.Decision quote =
            new PickupSlotSelection.Decision(snapshot.coverage(), snapshot.station(), slot);
    private final Proof proof = new Proof();
    private Consumer<Consumer<TerminalDeliveryFacts.BookingView>> provider = callback -> callback.accept(proof);
    private FreshBooking captured;
    private int deliveryWrites, pickupWrites;
    private boolean revoke, replay;
    private Runnable onPickup = () -> {};
    private final FreshDeliveryBaselineWorkflow workflow =
            new FreshDeliveryBaselineWorkflow(new TerminalDeliveryFacts() {
                @Override public <T> T read(com.elogistic.backend.orders.api.StationParcelReads.Access access,
                        List<Binding> items, Function<View, T> projection) {
                    throw new AssertionError("Reading terminal state is not fresh Booking evidence");
                }
                @Override public void initializeFresh(UUID shipment, UUID key, Consumer<BookingView> action) {
                    assertEquals(receipt.shipmentId(), shipment);
                    assertEquals(operation, key);
                    provider.accept(action);
                }
            }, view -> {
                assertSame(proof, view);
                assertEquals(0, pickupWrites);
                deliveryWrites++;
            });

    private static Ref ref() { return new Ref(randomUUID(), 1); }

    private final class Proof implements TerminalDeliveryFacts.BookingView {
        Object physical = resource;
        UUID shipment = receipt.shipmentId(), key = operation;
        List<Binding> items = snapshot.parcels().reversed();

        @Override public UUID shipmentId() { return shipment; }
        @Override public UUID operationKey() { return key; }
        @Override public List<Binding> bindings() { return items; }
        @Override public void requireCurrent(Object actual) {
            if (physical != actual) throw new IllegalStateException("FOREIGN_RESOURCE");
        }
    }

    @Override public Observation read(Access access, Snapshot locked) {
        throw new AssertionError("A sender-side read cannot create a Pickup baseline");
    }
    @Override public void initializeFresh(FreshBooking access, Snapshot booked) {
        captured = access;
        captured.requireCurrent(resource, booked);
        captured.requireNewBooking(resource, booked);
        assertSame(snapshot, booked);
        assertEquals(1, deliveryWrites);
        pickupWrites++;
        onPickup.run();
    }
    @Override public void requireCurrent(Object actual, Snapshot locked) {
        if (revoke || actual != resource || locked != snapshot) throw new IllegalStateException("SCOPE_LOST");
    }
    @Override public void requireNewBooking(Object actual, Snapshot booked) {
        requireCurrent(actual, booked);
        if (replay) throw new IllegalStateException("NOT_FRESH");
    }
    private final PickupRequestLock lock = org.mockito.Mockito.mock(PickupRequestLock.class);

    private void record(FreshPickupBookings requests) {
        PickupAssignmentHistory.Factory factory = (issued, proof) -> {
            assertSame(orders, issued);
            assertSame(resource, proof.requireLocked(issued.snapshot().request().id()));
            return this;
        };
        org.mockito.Mockito.when(lock.history(factory, orders)).thenAnswer(invocation ->
                factory.bind(orders, id -> {
                    assertEquals(snapshot.request().id(), id);
                    return resource;
                }));
        workflow.recordFreshPickup(lock, resource, operation, snapshot, quote, this, factory, requests);
    }

    @Test void linksOrdersRequestToBothDeliveryBaselinesAndExpiresItsProof() {
        var proofRef = new java.util.concurrent.atomic.AtomicReference<FreshPickupBookings.Admission>();
        record((physical, key, selected, admission, next) -> {
            assertSame(resource, physical);
            assertEquals(operation, key);
            assertEquals(snapshot, selected);
            proofRef.set(admission);
            admission.requireFresh(resource, key, selected);
            assertEquals(0, deliveryWrites);
            assertEquals(0, pickupWrites);
            next.accept(orders);
            assertEquals(1, deliveryWrites);
            assertEquals(1, pickupWrites);
        });
        assertThrows(IllegalStateException.class, () -> proofRef.get().requireFresh(resource, operation, snapshot));
    }

    @Test void rejectsLostExclusiveRequestLockBeforeDispatch() {
        assertThrows(IllegalStateException.class, () -> record((r,k,s,a,next) -> {
            org.mockito.Mockito.doThrow(new IllegalStateException("CHANGE_LOCK_LOST")).when(lock)
                    .requireCurrent(resource, snapshot.request().id(), PickupRequestLock.Mode.CHANGE);
            next.accept(orders);
        }));
        assertEquals(0, deliveryWrites);
        assertEquals(0, pickupWrites);
    }

    @Test void requiresExactFreshOperationBeforeAnyBaseline() {
        assertThrows(IllegalStateException.class, () -> record((physical, key, selected, admission, next) ->
                admission.requireFresh(new Object(), key, selected)));
        assertThrows(IllegalStateException.class, () -> record((physical, key, selected, admission, next) ->
                admission.requireFresh(physical, randomUUID(), selected)));
        replay = true;
        assertThrows(IllegalStateException.class, () -> record((r,k,s,a,n) -> fail("Replay must not insert")));
        assertEquals(0, deliveryWrites);
        assertEquals(0, pickupWrites);
    }

    @Test void rejectsMissingOrSubstitutedRequestCallback() {
        assertThrows(IllegalStateException.class, () -> record((r,k,s,a,n) -> {}));
        var foreign = new Snapshot(ref(), receipt, snapshot.coverage(), snapshot.station(), slot, List.of(a,b));
        var changed = new Current(foreign, receipt, List.of(a,b));
        assertThrows(IllegalStateException.class, () -> record((r,k,s,access,n) -> n.accept(changed)));
        assertEquals(0, deliveryWrites);
        assertThrows(IllegalStateException.class, () -> record((r,k,s,access,n) -> {
            n.accept(orders);
            n.accept(orders);
        }));
        assertEquals(1, deliveryWrites);
        assertEquals(1, pickupWrites);
    }

    @Test void lateRevocationAbortsTheEntirePickupCallback() {
        assertThrows(IllegalStateException.class, () -> record((r,k,s,a,next) -> {
            next.accept(orders);
            revoke = true;
        }));
        assertEquals(1, pickupWrites);
    }

    private void initialize() {
        workflow.initializeFreshPickup(resource, operation, orders, quote, this, this);
    }

    @Test void requiresBothBaselinesForTheSameFreshReceiptAndCompleteLoad() {
        initialize();
        assertEquals(1, pickupWrites);
        assertEquals(1, deliveryWrites);
        replay = true;
        assertThrows(IllegalStateException.class, this::initialize);
        assertEquals(1, pickupWrites);
        assertEquals(1, deliveryWrites);
    }

    @Test void disabledOrDuplicateTerminalCallbackCannotSilentlyCompletePickup() {
        provider = callback -> {};
        assertThrows(IllegalStateException.class, this::initialize);
        assertEquals(0, deliveryWrites);
        assertEquals(0, pickupWrites);
        provider = callback -> { callback.accept(proof); callback.accept(proof); };
        assertThrows(IllegalStateException.class, this::initialize);
        assertEquals(1, deliveryWrites);
        assertEquals(1, pickupWrites);
    }

    @Test void rejectsAnotherReceiptResourceOrIncompleteBindingBeforeDispatch() {
        proof.key = randomUUID();
        assertThrows(IllegalStateException.class, this::initialize);
        proof.key = operation;
        proof.shipment = randomUUID();
        assertThrows(IllegalStateException.class, this::initialize);
        proof.shipment = receipt.shipmentId();
        proof.physical = new Object();
        assertThrows(IllegalStateException.class, this::initialize);
        proof.physical = resource;
        for (var items : List.of(List.of(a), List.of(a, a), List.of(a, new Binding(b.parcelId(), randomUUID())))) {
            proof.items = items;
            assertThrows(IllegalStateException.class, this::initialize);
        }
        assertEquals(0, deliveryWrites);
        assertEquals(0, pickupWrites);
    }

    @Test void rejectsAChangedStationCoverageSlotOrRescheduledRequest() {
        for (var changed : List.of(new PickupSlotSelection.Decision(ref(), snapshot.station(), slot),
                new PickupSlotSelection.Decision(snapshot.coverage(), ref(), slot),
                new PickupSlotSelection.Decision(snapshot.coverage(), snapshot.station(),
                        new Slot(ref(), slot.start(), slot.end(), slot.zone()))))
            assertThrows(IllegalStateException.class, () ->
                    workflow.initializeFreshPickup(resource, operation, orders, changed, this, this));
        var later = new Snapshot(new Ref(snapshot.request().id(), 2), receipt, snapshot.coverage(),
                snapshot.station(), slot, snapshot.parcels());
        assertThrows(IllegalStateException.class, () -> workflow.initializeFreshPickup(resource, operation,
                new Current(later, receipt, later.parcels()), quote, this, this));
        assertEquals(0, deliveryWrites);
        assertEquals(0, pickupWrites);
    }

    @Test void propagatesPickupInitializationFailure() {
        var failure = new IllegalStateException("INITIALIZATION_FAILED");
        onPickup = () -> { throw failure; };
        assertSame(failure, assertThrows(IllegalStateException.class, this::initialize));
    }

    @Test void rejectsLateResourceReplacement() {
        onPickup = () -> proof.physical = new Object();
        assertEquals("FOREIGN_RESOURCE", assertThrows(IllegalStateException.class, this::initialize).getMessage());
    }

    @Test void rejectsLateLossOfFreshBookingAuthority() {
        onPickup = () -> revoke = true;
        assertEquals("SCOPE_LOST", assertThrows(IllegalStateException.class, this::initialize).getMessage());
    }

    @Test void dispatchCannotKeepTheBookingProofOrUseItForAnotherSnapshot() {
        initialize();
        assertNotNull(captured);
        assertThrows(IllegalStateException.class, () -> captured.requireCurrent(resource, snapshot));
        assertThrows(IllegalStateException.class, () -> captured.requireNewBooking(resource, snapshot));
    }

    @Test void dispatchChecksStayOnTheIssuingThreadAndPhysicalResource() {
        onPickup = () -> {
            var other = new Snapshot(ref(), receipt, snapshot.coverage(), snapshot.station(), slot, snapshot.parcels());
            assertThrows(IllegalStateException.class, () -> captured.requireNewBooking(resource, other));
            assertThrows(IllegalStateException.class, () -> captured.requireCurrent(new Object(), snapshot));
            java.util.concurrent.CompletableFuture.runAsync(() ->
                assertThrows(IllegalStateException.class, () -> captured.requireNewBooking(resource, snapshot))).join();
        };
        initialize();
    }
}
