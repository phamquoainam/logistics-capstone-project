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

    /** A candidate revision only. Only Orders can persist it and report a committed cancellation. */
    static Optional<Ref> cancellationRevision(Ref expected, Result orders, PickupAssignmentHistory dispatch,
                                              PickupAssignmentHistory.Access access) {
        if (!beforeAssignment(expected, orders, dispatch, access)) return Optional.empty();
        return nextRevision(expected);
    }

    private static Optional<Ref> nextRevision(Ref locked) {
        if (locked.version() == Long.MAX_VALUE) return Optional.empty();
        return Optional.of(new Ref(locked.id(), locked.version() + 1));
    }

    /** Build the next revision under the same lock. Preserve the original Booking, location and exact load. */
    static Optional<Snapshot> reschedule(
            Ref expected, Result orders, PickupAssignmentHistory dispatch, PickupAssignmentHistory.Access access,
            BookedService booked, PublishedService published, Slot requested, PickupSlotSelection.Offer offer,
            Instant serverNow) {
        if (!(orders instanceof Current current) || requested == null
                || !beforeAssignment(expected, current, dispatch, access)) return Optional.empty();
        return PickupSlotSelection.select(booked, published, requested, offer, serverNow)
                .flatMap(next -> replacement(current.snapshot(),next));
    }

    static Optional<Snapshot> replacement(Snapshot original, PickupSlotSelection.Decision next) {
        var previous = original.slot().ref();
        var requested = next.slot().ref();
        if (!next.station().id().equals(original.station().id())
                || requested.id().equals(previous.id()) && requested.version() <= previous.version())
            return Optional.empty();
        return nextRevision(original.request()).map(revision -> new Snapshot(revision, original.booking(),
                next.coverage(), next.station(), next.slot(), original.parcels()));
    }
}
