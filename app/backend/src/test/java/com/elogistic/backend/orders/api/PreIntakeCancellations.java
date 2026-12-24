package com.elogistic.backend.orders.api;

import java.util.List;
import java.util.UUID;

/** Isolated D consumer contract. Called under current Station admission, after
 * the Intake lock, before physical acceptance. Success permits the remaining
 * Intake checks only. Any failure must abort the transaction. */
@FunctionalInterface
public interface PreIntakeCancellations {
    void requireNotCancelled(Object resource, UUID shipment, List<UUID> parcels);
}
