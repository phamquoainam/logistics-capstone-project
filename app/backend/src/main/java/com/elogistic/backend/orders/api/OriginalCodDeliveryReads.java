package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.UUID;

/** Receipt recovery only. The group and obligation come from Finance's original-key lookup.
 * No address, recipient, photo, storage handle or payment status crosses this boundary. */
public interface OriginalCodDeliveryReads {
    interface Access {
        /** Issuer checks the native session, current CONFIRM permissions and receipt scope.
         * Keep private checks through commit even after this public callback expires. */
        void requireOriginal(Object resource, String environment, UUID courier, UUID site,
                             UUID group, UUID obligation);
    }

    record Item(CompletedDeliveryOccurrences.Event event, UUID podId, long custodyVersion) {
        public Item {
            if (event == null || podId == null || podId.equals(new UUID(0, 0)) || custodyVersion < 2)
                throw new CompletedDeliveryOccurrences.Unavailable();
        }
        @Override public String toString() { return "CodDeliveryItem[redacted]"; }
    }

    /** Separate internal check for an already collected liability during Finance remittance.
     * Never authorize the Courier receipt endpoint with this proof. No Station supplied by a client. */
    interface Remittance {
        interface Proof {
            void requireCurrent(Object resource, String environment, UUID courier, UUID shipment,
                                UUID attempt, UUID obligation);
        }
        record Group(UUID station, List<Item> items) {
            public Group {
                if (station == null || station.equals(new UUID(0, 0)) || items == null || items.isEmpty())
                    throw new CompletedDeliveryOccurrences.Unavailable();
                items = List.copyOf(items);
            }
            @Override public String toString() { return "ConfirmedDeliveryGroup[redacted]"; }
        }
        Group requireGroup(Proof proof, UUID courier, UUID shipment, UUID attempt, UUID obligation);
    }

    /** Internal routing hint only. Resolve the original Station from an immutable V91
     * delivery under the admitted native Courier. Never project it to HTTP. This does not
     * authorize receipt access: require all CONFIRM grants and independently verify the
     * full receipt and V74 delivery set at that Station in the same transaction. */
    default UUID originalStation(CourierDeliveryCompletions.Access admission, UUID assignment, UUID shipment) {
        throw new CompletedDeliveryOccurrences.Unavailable();
    }

    /** Entire original shipment or unavailable. No live custody requirement after delivery. */
    List<Item> requireCompleted(Access access, UUID courier, UUID site, UUID group, UUID obligation);
}
