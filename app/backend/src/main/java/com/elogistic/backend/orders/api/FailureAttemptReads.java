package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Access;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;

/** Backend-only locator for the first Courier failure command and its original-key recovery.
 * The issuer verifies the exact operation, actor, Station, non-COD and physical binding,
 * retaining private checks on this transaction. Never expose the revision to a client.
 * A match proves only the immutable Release root, not absence of an attempt or write access. */
public interface FailureAttemptReads {
    Revision initial(Access proof, Release original);
}
