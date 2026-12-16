package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.History;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.PublishedService;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.util.Optional;

/**
 * Sender changes after admission and original-key recovery. The owner holds
 * the exclusive request lock and retains authorization and source checks through
 * commit. A new revision must consult the same request-wide Dispatch history.
 */
final class PickupRequestChanges {
    private PickupRequestChanges() {}

    static boolean beforeAssignment(Ref expected, Result orders, PickupAssignmentHistory dispatch,
                                    PickupAssignmentHistory.Access access) {
        if (!(orders instanceof Current current) || !current.snapshot().request().equals(expected)
                || dispatch == null || access == null) return false;
        var locked = current.snapshot();
        var observed = dispatch.read(access, locked);
        return observed != null && observed.history() == History.NEVER_ASSIGNED
                && locked.equals(observed.snapshot());
    }

    /** Validate a new time only. Preserve the original Booking, location and exact load. */
    static Optional<PickupSlotSelection.Decision> reschedule(
            Ref expected, Result orders, PickupAssignmentHistory dispatch, PickupAssignmentHistory.Access access,
            BookedService booked, PublishedService published, Slot requested, PickupSlotSelection.Offer offer,
            Instant serverNow) {
        if (!(orders instanceof Current current) || requested == null
                || !beforeAssignment(expected, current, dispatch, access)) return Optional.empty();
        var original = current.snapshot();
        var previous = original.slot().ref();
        if (requested.ref().id().equals(previous.id()) && requested.ref().version() <= previous.version())
            return Optional.empty();
        return PickupSlotSelection.select(booked, published, requested, offer, serverNow)
                .filter(next -> next.station().id().equals(original.station().id()));
    }
}
