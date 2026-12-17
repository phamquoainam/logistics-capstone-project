package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import java.util.UUID;

/** BC-074 Dispatch gate for live failure commands and exact-key receipts.
 * Invoke from the native Courier workflow in the owning transaction on every
 * attempt, including replay. Never substitute DELIVERY_CONFIRM or a prior result.
 * Orders still owns the operation, original key, attempt and terminal facts.
 * The issuer must verify non-COD, restrictions, release lineage and POD separately.
 */
@FunctionalInterface
public interface DeliveryFailureAccess {
    void require(DeliveryAssignments.CourierAccess actor, Object resource, UUID site, Release effective);
}
