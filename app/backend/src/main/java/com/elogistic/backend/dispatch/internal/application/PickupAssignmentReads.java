package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.application.PickupReceivingReview.DispatchFacts;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Collected;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Handoff;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Held;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Result;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Revision;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.Receiving;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.StationScan;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** DSP-02/CUR-05 read inside the OPS-10 transaction. Never authorizes receipt replay or custody writes. */
public final class PickupAssignmentReads {
    private PickupAssignmentReads() {}

    /** Bound when the Station opens the scan set. Actor and Station come from live Operations admission. */
    public record Target(UUID actorId, Ref station, Ref request, Ref assignment, Ref attempt, UUID proofId) {}

    /** Only a completed and committed pickup. Neither a scan nor an in-progress attempt is a proof. */
    public record Proof(Ref attempt, Instant committedAt, Snapshot picked, Collected collected) {}

    /** Independently resolved facts. Current request and holder reads must not be reconstructed from proof. */
    public record Dispatch(Handoff activeAssignment, Proof committed, List<Held> holders) {
        public Dispatch { if (holders != null) holders = List.copyOf(holders); }
    }

    /**
     * Issued by the owner inside the receiving callback. Validate the actual transaction, thread,
     * actor, session, Site and operation before disclosure. Hold request/assignment and parcel locks
     * through commit. The owner retains private commit guards, never an escaped public callback.
     */
    public interface Source {
        void requireCurrent(Object physicalResource, UUID actorId, Ref station);
        Dispatch read(Ref attempt, Snapshot locked);
    }

    /** Resolve for every scan and before confirmation. A historical receipt needs a separate scoped read. */
    public static Result currentForReceiving(PickupRequestReads orders, PickupRequestReads.Access access,
                                             Source source, Object physicalResource, Target target,
                                             List<StationScan> stationScans) {
        if (stationScans == null) return Result.SOURCE_UNAVAILABLE;
        return inspect(orders, access, source, physicalResource, target, () -> stationScans, null).result();
    }

    /** Keep immutable facts only, never the public Orders view. Resolve scans after the Dispatch lock. */
    record Inspection(Result result, DispatchFacts facts, Instant committedAt) {}

    static Inspection inspect(PickupRequestReads orders, PickupRequestReads.Access access, Source source,
                              Object physicalResource, Target target, Supplier<List<StationScan>> scans,
                              PickupReceivingCommands.Scan pending) {
        if (orders == null || access == null || source == null || physicalResource == null || target == null
                || !present(target.actorId()) || target.station() == null || target.request() == null
                || target.assignment() == null || target.attempt() == null || !present(target.proofId()) || scans == null)
            return new Inspection(Result.SOURCE_UNAVAILABLE, null, null);
        source.requireCurrent(physicalResource, target.actorId(), target.station());
        var receiving = new Receiving(target.proofId(), target.station().id(), target.actorId());
        class Locked implements java.util.function.Function<Snapshot, DispatchFacts> {
            private DispatchFacts facts;
            private Instant committedAt;
            @Override public DispatchFacts apply(Snapshot selected) {
                source.requireCurrent(physicalResource, target.actorId(), target.station());
                var snapshot = source.read(target.attempt(), selected);
                source.requireCurrent(physicalResource, target.actorId(), target.station());
                facts = dispatchFacts(target, snapshot, scans);
                if (facts != null) committedAt = snapshot.committed().committedAt();
                return facts;
            }
        }
        var locked = new Locked();
        var result = PickupReceivingReview.checkLocked(orders, access, physicalResource, target.request(), receiving, locked, pending);
        source.requireCurrent(physicalResource, target.actorId(), target.station());
        boolean matched = result == (pending == null ? Result.EXACT_SET : Result.SCAN_MATCH);
        if (matched && locked.facts == null) return new Inspection(Result.SOURCE_UNAVAILABLE, null, null);
        return new Inspection(result, matched ? locked.facts : null, matched ? locked.committedAt : null);
    }

    /** Only expose the selected immutable proof to OPS-10. A replacement needs a fresh scan set. */
    private static DispatchFacts dispatchFacts(Target target, Dispatch snapshot, Supplier<List<StationScan>> load) {
        if (snapshot == null || snapshot.activeAssignment() == null || snapshot.committed() == null
                || snapshot.holders() == null) return null;
        var active = snapshot.activeAssignment();
        var proof = snapshot.committed();
        if (proof.committedAt() == null || proof.picked() == null || proof.collected() == null
                || !target.station().equals(proof.picked().station())
                || !target.assignment().equals(ref(active.assignment()))
                || !target.attempt().equals(proof.attempt())
                || !target.proofId().equals(proof.collected().proofId())) return null;
        var scans = load.get();
        if (scans == null) return null;
        for (var scan : scans) {
            if (scan == null || scan.observedAt() == null || scan.observedAt().isBefore(proof.committedAt())) return null;
        }
        return new DispatchFacts(proof.picked(), active, proof.collected(), snapshot.holders(), scans);
    }

    private static Ref ref(Revision revision) {
        return revision != null && present(revision.id()) && revision.version() > 0
                ? new Ref(revision.id(), revision.version()) : null;
    }

    private static boolean present(UUID value) { return value != null && !value.equals(new UUID(0, 0)); }
}
