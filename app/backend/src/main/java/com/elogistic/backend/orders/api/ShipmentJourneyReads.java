package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Non-personal shipment facts. The workflow supplies an admitted site or an already owned shipment. */
public interface ShipmentJourneyReads {
    interface Access { void requireCurrent(Object transaction); }
    record Dimensions(long weightGrams, long lengthMm, long widthMm, long heightMm) {}
    record Shipment(UUID id, String code, Instant booked, List<UUID> parcels, String originCode,
                    String tariffVersion, Map<UUID,Dimensions> dimensions) {
        public Shipment(UUID id, String code, Instant booked, List<UUID> parcels, String originCode) {
            this(id,code,booked,parcels,originCode,null,Map.of());
        }
    }
    record Event(UUID shipment, UUID parcel, String status, Instant at) {}
    record History(List<Event> events, List<UUID> held) {}
    List<Shipment> page(Access access, String origin, UUID pickupSite, List<UUID> received,
                        UUID exact, UUID parcel, UUID after);
    record Attempt(UUID parcelId, UUID assignmentId, UUID courierId, int attempt, String reason,
                   Instant occurredAt, Instant proposedAt, String decision, boolean nonCod) {}
    List<Attempt> attempts(Access access, UUID shipment);
    UUID pickupRequest(Access access, UUID shipment, UUID site);
    History history(Access access, List<UUID> shipments);
}
