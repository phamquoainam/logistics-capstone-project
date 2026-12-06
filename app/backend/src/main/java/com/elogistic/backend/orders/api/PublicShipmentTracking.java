package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.*;

/** Separate, explicit public allowlist. A reference NEVER grants private access. */
public interface PublicShipmentTracking {
    enum Progress { BOOKED, AT_STATION, HANDOVER_RECORDED, MOVEMENT_RECORDED, DELIVERED }
    enum MilestoneType { BOOKING_CONFIRMED, STATION_ACCEPTED, HANDOVER_RECORDED, DEPARTURE_RECORDED, ARRIVAL_RECORDED, RECEIVING_RECORDED, DELIVERY_CONFIRMED }
    record Milestone(MilestoneType type, Instant occurredAt) {}
    record View(String schemaVersion, Progress progress, List<Milestone> milestones, boolean simulation) {
        public View { milestones=List.copyOf(milestones); }
    }
    record Reference(String reference) {
        @Override public String toString(){return "PublicTrackingReference[redacted]";}
    }
    enum Code { LOOKUP_NOT_FOUND, PUBLIC_TRACKING_UNAVAILABLE }
    final class Failure extends RuntimeException {
        public final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
    }
    Reference personalReference(ShippingDrafts.Access access, UUID shipmentId);
    Reference businessReference(BusinessPreparations.Access access, UUID shipmentId);
    /** Must run in one actual read-only snapshot. Never accepts an internal UUID. */
    View lookup(String reference);
    /** Internal composition only. The opaque reference is resolved by Orders,
     * never decoded or used as private authority. The callback may return only
     * coarse public milestones, not the supplied internal scope or source data. */
    interface RetainedMilestones {
        List<Milestone> read(Object physicalTransactionResource,UUID shipmentId,Set<UUID> parcelIds,Instant acceptedAt);
    }
    default View lookup(String reference,RetainedMilestones retained){throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);}
    /** Versioned coarse activity summary, never whole-Shipment transport or receipt status. */
    default View lookupLifecycle(String reference,RetainedMilestones retained){throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);}
    /** Coarse whole-Parcel Delivery summary; no new lookup or private authority. */
    default View lookupDelivery(String reference,RetainedMilestones retained){throw new Failure(Code.PUBLIC_TRACKING_UNAVAILABLE);}
}
