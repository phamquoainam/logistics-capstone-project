package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Internal source-to-owner discovery only, not recipient/read authorization.
 * Workflow must supply genuine retained-source proof and separately lock/recheck
 * Identity eligibility and Merchant current initial-Owner/read scope. No bean or
 * human/machine issuer is created by this owning metadata port. */
public interface ShipmentNoticeBindings {
    interface Access {
        /** Live issued source proof for this exact Shipment/Parcel subset and physical transaction. */
        void requireCurrent(Object physicalTransactionResource,UUID shipmentId,Set<UUID> parcelIds);
    }
    enum OwnerKind { PERSONAL, BUSINESS }
    record Scope(UUID shipmentId,OwnerKind ownerKind,UUID personalOwnerId,UUID organizationId,UUID facilityId) {
        @Override public String toString(){return "ShipmentNoticeBinding[redacted]";}
    }
    Scope read(Access access,UUID shipmentId,Set<UUID> parcelIds);
    /** Immutable whole-Shipment metadata, admitted by a genuine source subset.
     * This is not recipient authorization and never leaves the internal port. */
    record Shipment(Scope scope,Set<UUID> parcelIds,Instant createdAt) {
        public Shipment { parcelIds=Set.copyOf(parcelIds); }
        @Override public String toString(){return "NoticeShipment[redacted]";}
    }
    default Shipment whole(Access access,UUID shipmentId,Set<UUID> sourceParcels){throw new Unavailable();}
    final class Unavailable extends RuntimeException {
        public Unavailable(){super("NOTICE_SHIPMENT_BINDING_UNAVAILABLE");}
    }
}
