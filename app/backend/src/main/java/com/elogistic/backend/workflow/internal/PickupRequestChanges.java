package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.PublishedService;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.util.Optional;

/**
 * Compare current facts for a sender change, after admission and original-key recovery.
 * The owner must hold the same exclusive request lock as assignment and retain
 * authorization and source checks through commit. These comparisons confer no rights.
 */
final class PickupRequestChanges {
    private PickupRequestChanges() {}

    /**
     * Internal observation of the Dispatch history for the locked Orders snapshot.
     * NEVER_ASSIGNED requires positive, complete evidence. A revoked assignment is
     * still assignment history. A missing row, empty pool or failed read is unavailable.
     */
    enum History { NEVER_ASSIGNED, ASSIGNED, UNAVAILABLE }
    record Observation(Snapshot snapshot, History history) {}

    static boolean beforeAssignment(Ref expected, Result orders, Observation dispatch) {
        return orders instanceof Current current
                && current.snapshot().request().equals(expected)
                && dispatch != null && dispatch.history() == History.NEVER_ASSIGNED
                && current.snapshot().equals(dispatch.snapshot());
    }

    /** Validate a new time only. Preserve the original Booking, location and exact load. */
    static Optional<PickupSlotSelection.Decision> reschedule(
            Ref expected, Result orders, Observation dispatch, BookedService booked,
            PublishedService published, Slot requested, PickupSlotSelection.Offer offer, Instant serverNow) {
        if (!beforeAssignment(expected, orders, dispatch) || requested == null) return Optional.empty();
        var original = dispatch.snapshot();
        var previous = original.slot().ref();
        if (requested.ref().id().equals(previous.id()) && requested.ref().version() <= previous.version())
            return Optional.empty();
        return PickupSlotSelection.select(booked, published, requested, offer, serverNow)
                .filter(next -> next.station().id().equals(original.station().id()));
    }
}
