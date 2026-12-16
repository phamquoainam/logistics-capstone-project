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

    /** Entire original shipment or unavailable. No live custody requirement after delivery. */
    List<Item> requireCompleted(Access access, UUID courier, UUID site, UUID group, UUID obligation);
}
