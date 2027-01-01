package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Owning physical facts only. A complete Receiving chain is never, on its own,
 * Delivery eligibility, assignment, release or Delivered/POD authority. */
public interface DestinationDeliveryFacts {
    String SCHEMA="DESTINATION_DELIVERY_FACTS_1";
    /** Native Operations identity only; this reader issues the actual held proof. */
    interface Access extends LinehaulHandover.OpsAccess {}
    record Site(UUID id,String code,String type,String areaCode,long version) {}
    record Receiving(UUID receiptId,UUID movementId,UUID tripId,long tripVersion,
                     UUID arrivalId,Instant confirmedAt,StationNetworkRoutes.Route route) {}
    record Discrepancy(UUID id,LinehaulReceiving.DiscrepancyKind kind,Instant recordedAt) {}
    /** Initial intake can have no receiving/current movement and zero completed
     * legs. Only exact persisted affected hold bindings appear in discrepancies. */
    record Held(UUID parcelId,UUID shipmentId,long custodyVersion,UUID currentMovementId,
                Receiving receiving,long completedLegs,String physicalRevision,
                List<Discrepancy> discrepancies) {
        public Held { discrepancies=List.copyOf(discrepancies); }
        /** V112 verifies Pickup v1->v2 and each subsequent handover/receiving pair.
         * This path remains outside the last-mile Assignment and Release policy. */
        public boolean pickupArrival() {
            return receiving==null && currentMovementId!=null && !currentMovementId.equals(new UUID(0,0))
                && custodyVersion>=4 && custodyVersion%2==0 && completedLegs==(custodyVersion-2)/2;
        }
        /** A Pickup intake alone is never a receiving proof. V112 counts legs after the v2 Station receipt. */
        public boolean receivedPickup() {
            return receiving != null && custodyVersion >= 4 && custodyVersion % 2 == 0
                    && completedLegs == (custodyVersion - 2) / 2;
        }
        /** TEST V106 retains the current movement, but never offers Pickup intake,
         * Handback or reverse Receiving as a last-mile delivery receipt. */
        public boolean nonDeliveryReceipt() {
            return receiving==null && currentMovementId!=null && !currentMovementId.equals(new UUID(0,0))
                && (custodyVersion==2 && completedLegs==0
                    || custodyVersion>=5 && custodyVersion%2==1 && completedLegs==(custodyVersion-3)/2);
        }
    }
    record Page(String schemaVersion,Site site,List<Held> items,long total,UUID nextAfter) {
        public Page { items=List.copyOf(items); }

        /** Total includes held rows before the cursor. Only the first page has a
         * known offset. A next cursor proves at least one more row exists. */
        public boolean matchesWindow(UUID exact, UUID after, int limit) {
            int count = items.size();
            if (limit < 1 || limit > 50 || total < count || count > limit) return false;
            if (exact != null && (after != null || total > 1)) return false;
            if (nextAfter != null && (count != limit || total <= count)) return false;
            return after != null || count == Math.min(total, limit) && (nextAfter != null) == (total > limit);
        }
    }
    /** Synchronous, thread/resource-bound issued proof, not a retained capability.
     * Downstream write workflows need their own locked source revalidation;
     * they cannot retain this read view or infer release from its copied metadata. */
    interface View {
        Page page();
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId,UUID shipmentId);
    }
    <T>T list(Access access,UUID siteId,UUID exactParcelId,UUID after,int limit,Function<View,T> projection);
    <T>T detail(Access access,UUID siteId,UUID parcelId,Function<View,T> projection);
    enum Code { VALIDATION_FAILED,SESSION_INVALID,AUTHORITY_REQUIRED,RESOURCE_NOT_FOUND,ELIGIBILITY_UNAVAILABLE }
    final class Failure extends RuntimeException {
        private final Code code;
        public Failure(Code code){super(code.name());this.code=code;}
        public Code code(){return code;}
    }
}
