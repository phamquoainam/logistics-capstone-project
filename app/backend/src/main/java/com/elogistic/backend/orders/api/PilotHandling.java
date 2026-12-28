package com.elogistic.backend.orders.api;
import java.time.Instant;
import java.util.*;
/** Orders-owned stable labels and business events; Carrier access rechecks live scoped authority. */
public interface PilotHandling {
    interface CarrierAccess {UUID actorId();UUID requestId();String stationCode();void requireCurrent();}
    /**
     * Server-only facts from a new Station CONFIRM. The request and Station references
     * come from the locked target. Dispatch supplies the receipt tuple and exact load.
     * Neither a scan nor recovery may invoke this writer.
     */
    record PickupStationEvent(PickupRequestReads.Ref request, PickupRequestReads.Ref station,
                              UUID eventId, UUID shipmentId, String stationCode, UUID actorId,
                              String environment, Instant occurredAt, List<StationParcelReads.Binding> parcels) {
        public PickupStationEvent {
            Objects.requireNonNull(request);
            Objects.requireNonNull(station);
            if (eventId == null || eventId.equals(new UUID(0,0)) || shipmentId == null
                    || shipmentId.equals(new UUID(0,0)) || actorId == null || actorId.equals(new UUID(0,0))
                    || stationCode == null || !stationCode.matches("[A-Z0-9][A-Z0-9-]{0,31}")
                    || occurredAt == null || occurredAt.getNano() % 1000 != 0
                    || environment == null || !Set.of("LOCAL","TEST").contains(environment))
                throw new IllegalArgumentException("PICKUP_STATION_EVENT_INVALID");
            parcels = List.copyOf(parcels);
            if (parcels.isEmpty() || parcels.stream().anyMatch(p -> !shipmentId.equals(p.shipmentId())
                    || p.parcelId() == null || p.parcelId().equals(new UUID(0,0)))
                    || new HashSet<>(parcels).size() != parcels.size())
                throw new IllegalArgumentException("PICKUP_STATION_LOAD_INVALID");
            parcels = parcels.stream().sorted(Comparator.comparing(StationParcelReads.Binding::parcelId)).toList();
        }

        public void requireExact(PickupRequestReads.Snapshot selected, String configuredEnvironment,
                                 UUID admittedActor, String admittedStation) {
            if (!actorId.equals(admittedActor) || !stationCode.equals(admittedStation)
                    || !environment.equals(configuredEnvironment) || !request.equals(selected.request())
                    || !station.equals(selected.station()) || !shipmentId.equals(selected.booking().shipmentId())
                    || !parcels.equals(selected.parcels()))
                throw new IllegalStateException("PICKUP_RECEIPT_MISMATCH");
        }

        @Override public String toString() { return "PickupStationEvent[redacted]"; }
    }

    /** Workflow retains live Station CONFIRM authority and locks through transaction completion. */
    interface PickupConfirmation extends CarrierAccess, PickupRequestReads.Access {}

    default void acceptPickup(Object resource, PickupConfirmation actor, PickupStationEvent event) {
        throw new IllegalStateException("PICKUP_TRACKING_UNAVAILABLE");
    }
    record ParcelState(UUID parcelId,int parcelNumber,String barcode,String state) {}
    record Event(UUID id,String type,String stationCode,Instant occurredAt,String provenance) {}
    record Handling(UUID shipmentId,String state,long version,List<ParcelState> parcels,List<Event> events,boolean labelAvailable,boolean simulation) {
        public Handling {parcels=List.copyOf(parcels);events=List.copyOf(events);}
    }
    record Cargo(PilotShipments.Shipment shipment,Handling handling) {public String dropOffCode(){return shipment.quote().route().dropOffCode();}@Override public String toString(){return "PilotCargo[redacted]";}}
    record CarrierCargo(UUID shipmentId,String shipmentCode,String ownerType,UUID accountId,UUID organizationId,UUID facilityId,
                        UUID quoteId,long totalVnd,Instant createdAt,ShippingDrafts.Input input,com.elogistic.backend.pricing.api.PilotQuotes.Route route,
                        List<PilotShipments.Parcel> parcels,Handling handling) {
        public CarrierCargo {
            parcels=List.copyOf(parcels);
            Objects.requireNonNull(createdAt,"CARRIER_BOOKING_TIME_REQUIRED");
            if (!("PERSONAL".equals(ownerType)&&accountId!=null&&organizationId==null&&facilityId==null)
                && !("BUSINESS".equals(ownerType)&&accountId==null&&organizationId!=null)) throw new IllegalArgumentException("CARRIER_OWNER_BINDING_REQUIRED");
        }
        @Override public String toString(){return "CarrierCargo[redacted]";}
    }
    default CarrierCargo carrierLookup(CarrierAccess actor,String barcode){throw new IllegalStateException("CARRIER_HANDLING_UNAVAILABLE");}
    default com.elogistic.backend.pricing.api.RoadService carrierService(CarrierAccess actor,UUID shipment){
        throw new IllegalStateException("CARRIER_SERVICE_UNAVAILABLE");
    }
    default CarrierCargo carrierAtStation(CarrierAccess actor,UUID shipment){throw new IllegalStateException("CARRIER_HANDLING_UNAVAILABLE");}
    default void carrierAccept(CarrierAccess actor,UUID shipment,long expectedVersion,UUID acceptanceId,Instant occurredAt){throw new IllegalStateException("CARRIER_HANDLING_UNAVAILABLE");}
    default byte[] carrierLabel(CarrierAccess actor,UUID shipment){throw new IllegalStateException("CARRIER_HANDLING_UNAVAILABLE");}
    default Handling businessSelf(BusinessPreparations.Access actor,UUID shipment){throw new IllegalStateException("CARRIER_HANDLING_UNAVAILABLE");}
    Handling self(ShippingDrafts.Access access,UUID shipment);
    Cargo lookup(CarrierAccess access,String barcode);
    Cargo atStation(CarrierAccess access,UUID shipment);
    void accept(CarrierAccess access,UUID shipment,long expectedVersion,UUID acceptance,Instant occurredAt);
    byte[] label(ShippingDrafts.Access access,UUID shipment);
    byte[] stationLabel(CarrierAccess access,UUID shipment);
}
