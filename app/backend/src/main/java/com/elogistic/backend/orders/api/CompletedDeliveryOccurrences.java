package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Retained owning DELIVERY_COMPLETED_1 facts, never a Customer/Public projection
 * or a recipient grant. Caller still enforces current Shipment authorization.
 * Positions are commit-safe persisted facts, not timestamp/sequence allocation order. */
public interface CompletedDeliveryOccurrences {
    String SCHEMA = "DELIVERY_COMPLETED_1";
    record Event(UUID id,long position,UUID attemptId,StationParcelReads.Binding binding,
                 CourierDeliveryCompletions.Reference assignment,UUID releaseMovementId,UUID courierId,Instant occurredAt) {
        public Event {
            idCheck(id);idCheck(attemptId);idCheck(releaseMovementId);idCheck(courierId);
            if(binding!=null){idCheck(binding.parcelId());idCheck(binding.shipmentId());}
            if(position<1||position>9_007_199_254_740_991L||binding==null||assignment==null||occurredAt==null)
                throw new IllegalArgumentException("DELIVERY_SOURCE_EVENT_INVALID");
        }
        @Override public String toString(){return "CompletedDeliveryEvent[redacted]";}
    }
    record Page(List<Event> items,long nextPosition) {
        public Page { items=List.copyOf(items);if(items.size()>50||nextPosition<0||nextPosition>9_007_199_254_740_991L)
            throw new IllegalArgumentException("DELIVERY_SOURCE_PAGE_INVALID"); }
    }
    Page read(long afterPosition,int limit);
    Page forShipment(UUID shipmentId,long afterPosition,int limit);
    Optional<Event> find(UUID eventId);
    final class Unavailable extends RuntimeException {public Unavailable(){super("DELIVERY_COMPLETION_SOURCE_UNAVAILABLE");}}
    private static void idCheck(UUID value){if(value==null||value.equals(new UUID(0,0)))throw new IllegalArgumentException("DELIVERY_SOURCE_ID_REQUIRED");}
}
