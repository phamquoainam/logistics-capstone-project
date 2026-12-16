package com.elogistic.backend.identity.api.staff;

import java.util.UUID;
import java.util.function.Function;

/** Identity-owned OPS audience. A constructed record never conveys authority. */
public interface OperationalStaffAdmission {
    record Subject(UUID accountId, String displayName, long securityVersion) {}
    record Context(UUID requestId, UUID sessionId, Subject actor) {}
    <T> T execute(String encodedAccess, UUID requestId, Function<Context,T> work);
    default void requireCurrent(Context context) { throw new IllegalStateException("OPS_CONTEXT_REQUIRED"); }
    /** Verify the issued context against the caller's actual Spring transaction resource. */
    default void requireCurrent(Context context, Object physicalTransactionResource) {
        throw new IllegalStateException("OPS_PHYSICAL_TRANSACTION_REQUIRED");
    }
    /** Target check inside an admitted Pickup assignment only. Does not authorize a Courier session. */
    default void requirePickupCourier(Context context, Object resource, UUID courierId) {
        throw new IllegalStateException("PICKUP_COURIER_UNAVAILABLE");
    }
    /** Only after Dispatcher WRITE, Station, slot and capacity checks. Empty means verified ineligible. */
    default java.util.Optional<String> pickupCourierDisplayName(Context issued, Object resource, UUID courierId) {
        throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
    }
    default void meaningfulAction(Context context) { requireCurrent(context); }
}
