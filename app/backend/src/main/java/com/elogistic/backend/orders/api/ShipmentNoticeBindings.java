package com.elogistic.backend.orders.api;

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
    final class Unavailable extends RuntimeException {
        public Unavailable(){super("NOTICE_SHIPMENT_BINDING_UNAVAILABLE");}
    }
}
