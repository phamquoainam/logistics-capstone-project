package com.elogistic.backend.dispatch.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CurrentDeliveryFactsTests {
    private static final UUID SITE = UUID.randomUUID();
    private static final UUID PARCEL = UUID.randomUUID();
    private static final UUID SHIPMENT = UUID.randomUUID();

    @Test
    void emptyPageStillCarriesBothAuthoritativeSourceAttestations() {
        var snapshot = snapshot(List.of());

        assertEquals(List.of(), snapshot.items());
        assertNotNull(snapshot.assignmentSource());
        assertNotNull(snapshot.terminalDeliverySource());
        snapshot.requireExactRequest(SITE, List.of());
    }

    @Test
    void snapshotMustMatchTheExactRequestedSiteAndBindingOrder() {
        var first = new StationParcelReads.Binding(PARCEL, SHIPMENT);
        var second = new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
        var snapshot = snapshot(List.of(fact(first), fact(second)));

        snapshot.requireExactRequest(SITE, List.of(first, second));
        assertThrows(
            IllegalArgumentException.class,
            () -> snapshot.requireExactRequest(SITE, List.of(second, first))
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> snapshot.requireExactRequest(UUID.randomUUID(), List.of(first, second))
        );
    }

    @Test
    void availableNoneIsDistinctFromUnavailable() {
        var fact = fact(new StationParcelReads.Binding(PARCEL, SHIPMENT));
        var available = new CurrentDeliveryFacts.Available(snapshot(List.of(fact)));
        var unavailable = new CurrentDeliveryFacts.Unavailable(
            CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE
        );

        assertInstanceOf(CurrentDeliveryFacts.None.class, available.snapshot().items().get(0).assignment());
        assertInstanceOf(CurrentDeliveryFacts.Unavailable.class, unavailable);
    }

    @Test
    void snapshotRejectsDuplicateBindingsAndMissingSourceRevision() {
        var fact = fact(new StationParcelReads.Binding(PARCEL, SHIPMENT));

        assertThrows(IllegalArgumentException.class, () -> snapshot(List.of(fact, fact)));
        var conflictingShipment = fact(new StationParcelReads.Binding(PARCEL, UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class, () -> snapshot(List.of(fact, conflictingShipment)));
        assertThrows(
            IllegalArgumentException.class,
            () -> new CurrentDeliveryFacts.Source(new UUID(0, 0), 1)
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> new CurrentDeliveryFacts.Source(UUID.randomUUID(), 0)
        );
        assertThrows(
            NullPointerException.class,
            () -> new CurrentDeliveryFacts.Snapshot(
                CurrentDeliveryFacts.SCHEMA,
                SITE,
                null,
                new CurrentDeliveryFacts.Source(UUID.randomUUID(), 1),
                List.of()
            )
        );
    }

    @Test
    void presentTerminalDeliveryRequiresGenuineAttemptAndEventMetadata() {
        assertThrows(
            IllegalArgumentException.class,
            () -> new CurrentDeliveryFacts.Delivered(new UUID(0, 0), UUID.randomUUID(), Instant.now())
        );
        assertThrows(
            IllegalArgumentException.class,
            () -> new CurrentDeliveryFacts.Delivered(UUID.randomUUID(), new UUID(0, 0), Instant.now())
        );
        assertThrows(
            NullPointerException.class,
            () -> new CurrentDeliveryFacts.Delivered(UUID.randomUUID(), UUID.randomUUID(), null)
        );
    }

    private static CurrentDeliveryFacts.ParcelFact fact(StationParcelReads.Binding binding) {
        return new CurrentDeliveryFacts.ParcelFact(
            binding,
            new CurrentDeliveryFacts.None<>(),
            new CurrentDeliveryFacts.None<>()
        );
    }

    private static CurrentDeliveryFacts.Snapshot snapshot(List<CurrentDeliveryFacts.ParcelFact> items) {
        return new CurrentDeliveryFacts.Snapshot(
            CurrentDeliveryFacts.SCHEMA,
            SITE,
            new CurrentDeliveryFacts.Source(UUID.randomUUID(), 1),
            new CurrentDeliveryFacts.Source(UUID.randomUUID(), 1),
            items
        );
    }
}
