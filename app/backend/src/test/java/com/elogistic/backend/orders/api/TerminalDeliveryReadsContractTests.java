package com.elogistic.backend.orders.api;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Synthetic contract checks only: no producer, Booking or Delivery/POD runtime claim. */
class TerminalDeliveryReadsContractTests {
    private static final UUID ZERO = new UUID(0, 0);
    private static StationParcelReads.Binding binding() {
        return new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
    }
    private static TerminalDeliveryReads.Source source() {
        return new TerminalDeliveryReads.Source(UUID.randomUUID(), 1,
            new TerminalDeliveryReads.Policy("SOURCE_POLICY_TEST", "1"));
    }
    private static TerminalDeliveryReads.Item none(StationParcelReads.Binding binding) {
        return new TerminalDeliveryReads.Item(binding, new TerminalDeliveryReads.None());
    }
    @Test void emptyRequestStillRequiresSourceAndPolicyAttestation() {
        var snapshot = new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, source(), List.of());
        snapshot.requireExactRequest(List.of());
        assertNotNull(snapshot.source().policy());
        assertThrows(NullPointerException.class, () -> new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, null, List.of()));
        assertThrows(NullPointerException.class, () -> new TerminalDeliveryReads.Source(UUID.randomUUID(), 1, null));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Source(ZERO, 1, source().policy()));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Source(UUID.randomUUID(), 0, source().policy()));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Policy("", "1"));
    }
    @Test void exactBindingOrderAndImmutableInputArePreserved() {
        var first = binding();var second = binding();var input = new ArrayList<>(List.of(none(first), none(second)));
        var snapshot = new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, source(), input);
        input.clear();snapshot.requireExactRequest(List.of(first, second));
        assertEquals(2, snapshot.items().size());
        assertThrows(IllegalArgumentException.class, () -> snapshot.requireExactRequest(List.of(second, first)));
        assertThrows(IllegalArgumentException.class, () -> snapshot.requireExactRequest(List.of(first)));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.items().clear());
    }
    @Test void duplicateParcelCannotMasqueradeAsTwoDifferentShipmentBindings() {
        var first = binding();var foreign = new StationParcelReads.Binding(first.parcelId(), UUID.randomUUID());
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, source(), List.of(none(first), none(foreign))));
        assertThrows(IllegalArgumentException.class, () -> none(new StationParcelReads.Binding(ZERO, first.shipmentId())));
        assertThrows(IllegalArgumentException.class, () -> none(new StationParcelReads.Binding(first.parcelId(), ZERO)));
    }
    @Test void boundedBatchCannotBeSilentlyTruncatedOrGivenAnotherSchema() {
        var fifty = new ArrayList<TerminalDeliveryReads.Item>();
        for (int i = 0; i < 50; i++) fifty.add(none(binding()));
        var snapshot = new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, source(), fifty);
        assertEquals(50, snapshot.items().size());fifty.add(none(binding()));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Snapshot(TerminalDeliveryReads.SCHEMA, source(), fifty));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Snapshot("UNKNOWN_SCHEMA", source(), List.of()));
    }
    @Test void presentAndUnavailableNeverSubstituteForVerifiedAbsence() {
        var fact = new TerminalDeliveryReads.Delivered(UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH);
        assertEquals(fact, new TerminalDeliveryReads.Present(fact).value());
        assertInstanceOf(TerminalDeliveryReads.Unavailable.class,
            new TerminalDeliveryReads.Unavailable(TerminalDeliveryReads.UnavailableReason.SOURCE_INCOMPLETE));
        assertThrows(NullPointerException.class, () -> new TerminalDeliveryReads.Item(binding(), null));
        assertThrows(NullPointerException.class, () -> new TerminalDeliveryReads.Present(null));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Delivered(ZERO, UUID.randomUUID(), Instant.EPOCH));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeliveryReads.Delivered(UUID.randomUUID(), ZERO, Instant.EPOCH));
        assertThrows(NullPointerException.class, () -> new TerminalDeliveryReads.Delivered(UUID.randomUUID(), UUID.randomUUID(), null));
    }
    @Test void freshBookingRequiresNonemptyExactSingleShipmentParcelSet() {
        var first = binding();var original = new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), UUID.randomUUID(), List.of(first));
        assertEquals(List.of(first), original.bindings());
        assertThrows(IllegalArgumentException.class, () -> new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), ZERO, List.of(first)));
        assertThrows(IllegalArgumentException.class, () -> new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), UUID.randomUUID(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), UUID.randomUUID(), List.of(first, first)));
        assertThrows(IllegalArgumentException.class, () -> new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), UUID.randomUUID(), List.of(first, binding())));
    }
    @Test void originalBookingSetCannotChangeAfterProofIsIssued() {
        var first = binding();var second = new StationParcelReads.Binding(UUID.randomUUID(), first.shipmentId());
        var bindings = new ArrayList<>(List.of(first, second));var operation = UUID.randomUUID();
        var original = new FreshBookingSourceInitialization.OriginalBooking(first.shipmentId(), operation, bindings);
        bindings.clear();assertEquals(List.of(first, second), original.bindings());assertEquals(operation, original.operationKey());
        assertThrows(UnsupportedOperationException.class, () -> original.bindings().clear());
    }
}
