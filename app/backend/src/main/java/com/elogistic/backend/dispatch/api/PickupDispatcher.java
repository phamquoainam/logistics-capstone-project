package com.elogistic.backend.dispatch.api;

import java.util.UUID;

/** Workflow binds this check to the issued OPS context. No schedule or permission is inferred. */
public interface PickupDispatcher extends LinehaulHandover.OpsAccess {
    void requirePickupCourier(Object resource, UUID courierId);

    /** Identity must verify the exact target and retain its own private checks through commit. */
    default java.util.Optional<String> pickupCourierDisplayName(Object resource, UUID courierId) {
        throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
    }
}
