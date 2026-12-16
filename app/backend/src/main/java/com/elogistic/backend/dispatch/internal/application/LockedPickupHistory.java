package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.Objects;
import java.util.UUID;

/** Bound to one Dispatch transaction. Does not acquire or upgrade Orders locks. */
public final class LockedPickupHistory implements PickupAssignmentHistory {
    /** Complete request-wide count of actual assignments, not active rows at a particular revision. */
    public record Evidence(Snapshot initial, long assignments) {}

    public interface Ledger {
        /** Check the exclusive request lock, physical resource and thread. Retain checks until commit. */
        Object requireLocked(UUID requestId);
        /** Insert a unique baseline and all items. Never ignore an existing baseline. */
        void insertInitial(Snapshot booked);
        /** Reject partial data, unsupported schema or policy and any incomplete history. */
        Evidence completeHistory(UUID requestId);
    }

    private final Ledger ledger;

    public LockedPickupHistory(Ledger ledger) { this.ledger = Objects.requireNonNull(ledger); }

    @Override public void initializeFresh(FreshBooking access, Snapshot booked) {
        if (booked.request().version() != 1) throw new IllegalArgumentException("PICKUP_NOT_INITIAL");
        var resource = begin(access, booked);
        access.requireNewBooking(resource, booked);
        ledger.insertInitial(booked);
        Evidence saved = ledger.completeHistory(booked.request().id());
        if (saved == null || !booked.equals(saved.initial()) || saved.assignments() != 0)
            throw new IllegalStateException("PICKUP_BASELINE_UNVERIFIED");
        finish(access, booked, resource);
        access.requireNewBooking(resource, booked);
    }

    @Override public Observation read(Access access, Snapshot locked) {
        var resource = begin(access, locked);
        var evidence = ledger.completeHistory(locked.request().id());
        finish(access, locked, resource);
        return new Observation(locked, classify(locked, evidence));
    }

    private Object begin(Access access, Snapshot locked) {
        var resource = Objects.requireNonNull(ledger.requireLocked(locked.request().id()));
        access.requireCurrent(resource, locked);
        return resource;
    }

    private void finish(Access access, Snapshot locked, Object resource) {
        if (resource != ledger.requireLocked(locked.request().id()))
            throw new IllegalStateException("PICKUP_LOCK_LOST");
        access.requireCurrent(resource, locked);
    }

    private static History classify(Snapshot current, Evidence evidence) {
        if (evidence == null || evidence.initial() == null || evidence.assignments() < 0)
            return History.UNAVAILABLE;
        var original = evidence.initial();
        if (original.request().version() != 1 || !original.request().id().equals(current.request().id())
                || !original.booking().equals(current.booking()) || !original.parcels().equals(current.parcels())
                || !original.station().id().equals(current.station().id())
                || (current.request().version() == 1 && !original.equals(current))) return History.UNAVAILABLE;
        return evidence.assignments() == 0 ? History.NEVER_ASSIGNED : History.ASSIGNED;
    }
}
