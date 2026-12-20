package com.elogistic.backend.identity.api.staff;

import java.util.UUID;
import java.util.function.Function;

/** Identity-owned COURIER audience. A constructed record never conveys authority. */
public interface CourierAdmission {
    record Subject(UUID accountId, String displayName, long securityVersion) {}
    record Context(UUID requestId, UUID sessionId, Subject actor) {}
    <T> T execute(String encodedAccess, UUID requestId, Function<Context,T> work);
    default void requireCurrent(Context context) { throw new IllegalStateException("COURIER_CONTEXT_REQUIRED"); }
    default void requireCurrent(Context context,Object physicalTransactionResource) { throw new IllegalStateException("COURIER_CONTEXT_REQUIRED"); }
    /** Only for members of the active Pickup team after both Station checks. */
    default java.util.Optional<String> pickupMemberName(Context context, Object resource, UUID member,
            java.util.function.Supplier<? extends RuntimeException> changed) {
        throw new IllegalStateException("PICKUP_TEAM_UNAVAILABLE");
    }
    default void meaningfulAction(Context context) { requireCurrent(context); }
}
