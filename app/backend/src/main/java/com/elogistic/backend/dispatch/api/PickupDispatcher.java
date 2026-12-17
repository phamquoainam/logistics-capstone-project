package com.elogistic.backend.dispatch.api;

import java.util.UUID;

/** Workflow binds this check to the issued OPS context. No schedule or permission is inferred. */
public interface PickupDispatcher extends LinehaulHandover.OpsAccess {
    void requirePickupCourier(Object resource, UUID courierId);
}
