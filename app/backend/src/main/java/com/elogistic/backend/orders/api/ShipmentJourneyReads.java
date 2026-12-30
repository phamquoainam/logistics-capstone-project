package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Non-personal shipment facts. The workflow supplies an admitted site or an already owned shipment. */
public interface ShipmentJourneyReads {
    interface Access { void requireCurrent(Object transaction); }
    record Shipment(UUID id, String code, Instant booked, List<UUID> parcels, String originCode) {}
    record Event(UUID shipment, UUID parcel, String status, Instant at) {}
    record History(List<Event> events, List<UUID> held) {}
    List<Shipment> page(Access access, String origin, UUID pickupSite, List<UUID> received,
                        UUID exact, UUID parcel, UUID after);
    History history(Access access, List<UUID> shipments);
}
