package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.*;

/** Owning worker-only metadata capability, never an HTTP/customer DTO or new
 * Courier privilege. No history is deleted. Close metadata discovery before I/O. */
public interface CourierPodExpiryReads {
    record Cursor(Instant notBefore,UUID serverObjectId){
        public Cursor{if(notBefore==null||serverObjectId==null||serverObjectId.equals(new UUID(0,0)))throw new IllegalArgumentException("POD_EXPIRY_CURSOR_INVALID");}
        @Override public String toString(){return "PodExpiryCursor[redacted]";}
    }
    /** Only the original owning issuer may create this short-lived capability.
     * Deadline is immutable acceptedAt+7days or the original unaccepted reservation expiry.
     * Missing source, a caller clock/path/object ID or an expired Courier session is
     * not authority. Cleanup policy outlives the original human grant. */
    interface DueObject {
        UUID serverObjectId();CourierDeliveryCompletions.Content content();Instant notBefore();
        void requireCurrent();
    }
    record Page(List<DueObject> items,Cursor next){
        public Page{items=List.copyOf(items);if(items.size()>50||items.isEmpty()&&next!=null)throw new IllegalArgumentException("POD_EXPIRY_PAGE_INVALID");}
    }
    /** Fresh bounded READ_COMMITTED metadata transaction only. The returned issued
     * objects become usable after it closes; every I/O phase rechecks the original
     * row/environment/policy and actual DB due time. No native business callback. */
    Page due(Cursor after,int limit);
    final class Unavailable extends RuntimeException{public Unavailable(){super("POD_EXPIRY_SOURCE_UNAVAILABLE");}}
}
