package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.ShipmentMovementReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads;
import com.elogistic.backend.orders.api.ShipmentJourneyReads.Access;
import java.time.Instant;
import java.util.*;

/** Keep custody, successful delivery and physical return as separate facts. */
@org.springframework.stereotype.Component
@org.springframework.context.annotation.Profile("customer & identity & postgres & !production & !prod & !demo & !migration")
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="shipping.pilot.environment",havingValue="TEST")
public final class ShipmentJourney {
    private final ShipmentJourneyReads orders;
    private final ShipmentMovementReads dispatch;
    public ShipmentJourney(ShipmentJourneyReads orders, ShipmentMovementReads dispatch) {
        this.orders=orders;
        this.dispatch=dispatch;
    }

    record Fact(UUID parcel, String kind, Instant at, UUID site, String code, UUID manifest, UUID courier) {}
    record Facts(Map<UUID,List<Fact>> byShipment, Set<UUID> held) {}
    public record Milestone(UUID parcelId, String status, Instant occurredAt) {}

    Facts facts(Access access, List<UUID> ids) {
        var history=orders.history(access,ids);
        var grouped=new HashMap<UUID,List<Fact>>();
        for (var e: history.events()) grouped.computeIfAbsent(e.shipment(),key->new ArrayList<>())
                .add(new Fact(e.parcel(),e.status(),e.at(),null,null,null,null));
        for (var m: dispatch.movements(access,ids)) grouped.computeIfAbsent(m.shipment(),key->new ArrayList<>())
                .add(new Fact(m.parcel(),m.kind(),m.at(),m.site(),m.code(),m.manifest(),m.courier()));
        for (var events: grouped.values()) events.sort(Comparator.comparing(Fact::at));
        return new Facts(grouped,Set.copyOf(history.held()));
    }

    static List<Milestone> timeline(List<Fact> facts, List<UUID> parcels) {
        var returning=new HashSet<UUID>();
        var result=new LinkedHashSet<Milestone>();
        for (var fact:facts) {
            UUID id=fact.parcel();
            if (!parcels.contains(id)) throw new IllegalStateException("PARCEL_MISMATCH");
            boolean reverse=returning.contains(id);
            String status=switch (fact.kind()) {
                case "RETURN_APPROVED" -> { returning.add(id); yield null; }
                case "ACCEPTED","PICKUP_STATION_RECEIVING" -> "ACCEPTED";
                case "OUTBOUND_HANDOVER" -> reverse?"RETURNING":"HANDED_OVER";
                case "DEPARTED" -> reverse?"RETURNING":"IN_TRANSIT";
                case "DESTINATION_RECEIVING" -> reverse?"RETURNING":"RECEIVED";
                case "STATION_DELIVERY_RELEASE" -> "OUT_FOR_DELIVERY";
                case "STATION_HANDBACK" -> "HANDBACK";
                case "RETURN_TO_SENDER" -> "RETURNED";
                case "DELIVERED","CANCELLED","DELIVERY_FAILED","REATTEMPT" -> fact.kind();
                default -> throw new IllegalStateException("UNKNOWN_MOVEMENT");
            };
            if (status!=null) result.add(new Milestone(id,status,fact.at()));
        }
        return List.copyOf(result);
    }

    public Set<UUID> matching(Access access,String category,Map<UUID,List<UUID>> candidates) {
        if (!dispatch.available(access)) throw new CustomerDeliveryTracking.Unavailable();
        var history=facts(access,List.copyOf(candidates.keySet()));
        var matched=new HashSet<UUID>();
        candidates.forEach((shipment,parcels)->{
            var current=new HashMap<UUID,String>();
            for (var step:timeline(history.byShipment().getOrDefault(shipment,List.of()),parcels))
                current.put(step.parcelId(),step.status());
            boolean complete=!parcels.isEmpty() && current.size()==parcels.size();
            boolean match=switch (category) {
                case "TRANSIT" -> current.containsValue("IN_TRANSIT") || current.containsValue("OUT_FOR_DELIVERY");
                case "COMPLETED" -> complete && current.values().stream().allMatch("DELIVERED"::equals);
                case "RETURNED" -> complete && current.values().stream().allMatch("RETURNED"::equals);
                case "CANCELLED" -> complete && current.values().stream().allMatch("CANCELLED"::equals);
                default -> throw new IllegalArgumentException("UNKNOWN_JOURNEY_FILTER");
            };
            if (match) matched.add(shipment);
        });
        return matched;
    }

    public List<Milestone> afterSales(Access access,UUID shipment,List<UUID> parcels) {
        if (!dispatch.available(access)) throw new CustomerDeliveryTracking.Unavailable();
        var history=facts(access,List.of(shipment));
        var allowed=Set.of("DELIVERY_FAILED","REATTEMPT","HANDBACK","RETURNING","RETURNED","CANCELLED");
        return timeline(history.byShipment().getOrDefault(shipment,List.of()),parcels).stream()
                .filter(event -> allowed.contains(event.status())).toList();
    }
}
