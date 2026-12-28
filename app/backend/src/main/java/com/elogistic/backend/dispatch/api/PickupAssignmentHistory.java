package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.Objects;

/** L010 history for sender changes. No pool access, assignee identity or assignment authority. */
public interface PickupAssignmentHistory {
    enum History { NEVER_ASSIGNED, ASSIGNED, UNAVAILABLE }
    record Observation(Snapshot snapshot, History history) {
        public Observation {
            Objects.requireNonNull(snapshot);
            Objects.requireNonNull(history);
        }
    }

    /** Bind a single request using the original verified Orders revision, including after rescheduling. */
    interface Factory {
        PickupAssignmentHistory bind(PickupRequestReads.Current original, Exclusive exclusive);
    }

    /** Acquire after Identity and Network admission and before reading the selected revision. */
    interface Change {
        Exclusive acquire(Object resource, java.util.UUID requestId);
    }

    /** Workflow retains the actual exclusive lock, transaction and thread through commit. */
    interface Exclusive {
        Object requireLocked(java.util.UUID requestId);
    }

    /** Issued by Workflow. Check sender, tenant, action and exact locked Orders snapshot. */
    interface Access {
        void requireCurrent(Object resource, Snapshot locked);
    }

    /** A sender-change read cannot authorize creating evidence of absence. */
    interface FreshBooking extends Access {
        void requireNewBooking(Object resource, Snapshot booked);
    }

    /** Exactly once in the original Booking transaction. Never on replay, change or backfill. */
    void initializeFresh(FreshBooking access, Snapshot booked);

    /**
     * After exclusive request lock and fresh Orders read, before parcel locks.
     * Check the entire request history, including revoked and inactive assignments.
     * Missing baseline or incomplete history is unavailable. Retain private guards through commit.
     */
    Observation read(Access access, Snapshot locked);

    enum Recovery { AVAILABLE, PENDING }
    default Recovery recovery(Access access, Snapshot current) { return null; }

    /** A proposal from the original sender only. Rescheduling remains a separate Station action. */
    default java.time.Instant consent(Access access, Snapshot current, Snapshot next,
                                      java.util.UUID sender, java.util.UUID key) {
        throw new IllegalStateException("PICKUP_STALE");
    }
}
