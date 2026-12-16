package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Retained routing approval metadata only. Never a physical milestone, recipient entitlement or delivered notice. */
public record LinehaulRoutingOccurrence(String schemaVersion,UUID id,long position,UUID shipmentId,List<UUID> parcelIds,
    Type type,Instant occurredAt,String siteCode,UUID tripId,UUID rerouteRevisionId,long routeVersion) {
    public enum Type { LINEHAUL_REROUTE_APPROVED }
    public LinehaulRoutingOccurrence{parcelIds=List.copyOf(parcelIds);}
}
