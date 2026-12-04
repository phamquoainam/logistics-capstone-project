package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Internal retained metadata source for owning consumer composition, never an HTTP
 * or recipient-authority port. Only genuinely committed physical occurrences may
 * appear. Consumers authorize recipients and atomically deduplicate before ACK.
 */
public interface LinehaulOccurrences {
    enum Type { HANDOVER_CONFIRMED }
    record Occurrence(UUID id, long position, UUID shipmentId, List<UUID> parcelIds,
                      Type type, Instant occurredAt, String siteCode,
                      UUID tripId, UUID movementId) {
        public Occurrence { parcelIds=List.copyOf(parcelIds); }
    }
    record Page(List<Occurrence> items, Long nextPosition) {
        public Page { items=List.copyOf(items); }
    }
    Page read(long afterPosition, int limit);
    Page forShipment(UUID shipmentId, long afterPosition, int limit);
    Optional<Occurrence> find(UUID eventId);
    /** V2 uses a separate consumer checkpoint; V1 remains HANDOVER-only. These
     * are retained owning metadata, never recipient or physical command authority. */
    enum LifecycleType { HANDOVER_CONFIRMED, DEPARTED, ARRIVED, RECEIVING_CONFIRMED }
    enum CauseKind { OUTBOUND_HANDOVER, TRANSPORT_EVENT, RECEIVING_RECEIPT }
    record LifecycleOccurrence(UUID id,long position,UUID shipmentId,List<UUID> parcelIds,
                               LifecycleType type,Instant occurredAt,String siteCode,
                               UUID tripId,UUID movementId,CauseKind causeKind,UUID causeId) {
        public LifecycleOccurrence { parcelIds=List.copyOf(parcelIds); }
    }
    record LifecyclePage(List<LifecycleOccurrence> items,Long nextPosition) {
        public LifecyclePage { items=List.copyOf(items); }
    }
    default LifecyclePage readLifecycle(long afterPosition,int limit){throw new Unavailable();}
    default LifecyclePage forShipmentLifecycle(UUID shipmentId,long afterPosition,int limit){throw new Unavailable();}
    default Optional<LifecycleOccurrence> findLifecycle(UUID eventId){throw new Unavailable();}
    final class Unavailable extends RuntimeException {
        public Unavailable() { super("LINEHAUL_SOURCE_UNAVAILABLE"); }
    }
}
