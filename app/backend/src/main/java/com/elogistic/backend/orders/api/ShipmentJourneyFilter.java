package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Match only the owner- and facility-scoped candidates supplied by Orders. */
@FunctionalInterface
public interface ShipmentJourneyFilter {
    Set<UUID> matching(Map<UUID,List<UUID>> parcelsByShipment);
}
