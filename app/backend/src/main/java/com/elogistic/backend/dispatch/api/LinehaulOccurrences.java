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
    final class Unavailable extends RuntimeException {
        public Unavailable() { super("LINEHAUL_SOURCE_UNAVAILABLE"); }
    }
}
