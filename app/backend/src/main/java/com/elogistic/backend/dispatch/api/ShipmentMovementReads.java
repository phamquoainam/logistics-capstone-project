package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.ShipmentJourneyReads.Access;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ShipmentMovementReads {
    record Movement(UUID shipment, UUID parcel, String kind, Instant at, UUID site, String code,
                    UUID manifest, UUID courier) {}
    boolean available(Access access);
    List<UUID> received(Access access, UUID site, String code);
    List<Movement> movements(Access access, List<UUID> shipments);
}
