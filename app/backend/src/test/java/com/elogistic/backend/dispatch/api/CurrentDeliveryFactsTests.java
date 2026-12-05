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
    }

    @Test
    void availableNoneIsDistinctFromUnavailable() {
        var fact = new CurrentDeliveryFacts.ParcelFact(
            new StationParcelReads.Binding(PARCEL, SHIPMENT),
            new CurrentDeliveryFacts.None<>(),
            new CurrentDeliveryFacts.None<>()
        );
        var available = new CurrentDeliveryFacts.Available(snapshot(List.of(fact)));
        var unavailable = new CurrentDeliveryFacts.Unavailable(
            CurrentDeliveryFacts.UnavailableReason.SOURCE_UNAVAILABLE
        );

        assertInstanceOf(CurrentDeliveryFacts.None.class, available.snapshot().items().get(0).assignment());
        assertInstanceOf(CurrentDeliveryFacts.Unavailable.class, unavailable);
    }

    @Test
    void snapshotRejectsDuplicateBindingsAndMissingSourceRevision() {
        var fact = new CurrentDeliveryFacts.ParcelFact(
            new StationParcelReads.Binding(PARCEL, SHIPMENT),
            new CurrentDeliveryFacts.None<>(),
            new CurrentDeliveryFacts.None<>()
        );

        assertThrows(IllegalArgumentException.class, () -> snapshot(List.of(fact, fact)));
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
