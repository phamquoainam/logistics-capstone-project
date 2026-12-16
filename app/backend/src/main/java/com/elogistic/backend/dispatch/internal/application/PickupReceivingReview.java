package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation;
import com.elogistic.backend.dispatch.internal.domain.PickupInboundReconciliation.*;
import com.elogistic.backend.orders.api.PickupRequestReads;
import java.util.List;
import java.util.function.Supplier;

import static com.elogistic.backend.orders.api.PickupRequestReads.Purpose.RECEIVING;

/** Composes Orders and Dispatch observations for OPS-10. Does not admit an actor or move a parcel. */
public final class PickupReceivingReview {
    private PickupReceivingReview() {}

    /** The selection retained by Dispatch at assignment is independent of the live Orders read. */
    public record DispatchFacts(PickupRequestReads.Snapshot selected, Handoff assignment, Collected proof,
                                List<Held> holders, List<StationScan> scans) {
        public DispatchFacts {
            holders = holders == null ? null : List.copyOf(holders);
            scans = scans == null ? null : List.copyOf(scans);
        }
    }

    /**
     * Call inside the issued receiving scope. Lock the Orders request first. The Dispatch
     * supplier must lock and retain its sources on this resource through commit. Never use
     * a slot-selection deadline to invalidate a collection after the Courier has returned.
     */
    public static Result check(PickupRequestReads orders, PickupRequestReads.Access access, Object resource,
                               PickupRequestReads.Ref request, Receiving receiving, Supplier<DispatchFacts> dispatch) {
        return check(orders, access, resource, request, receiving, dispatch, null);
    }

    static Result check(PickupRequestReads orders, PickupRequestReads.Access access, Object resource,
                        PickupRequestReads.Ref request, Receiving receiving, Supplier<DispatchFacts> dispatch,
                        PickupReceivingCommands.Scan pending) {
        return checkLocked(orders, access, resource, request, receiving,
                dispatch == null ? null : ignored -> dispatch.get(), pending);
    }

    static Result checkLocked(PickupRequestReads orders, PickupRequestReads.Access access, Object resource,
                              PickupRequestReads.Ref request, Receiving receiving,
                              java.util.function.Function<PickupRequestReads.Snapshot, DispatchFacts> dispatch,
                              PickupReceivingCommands.Scan pending) {
        if (orders == null || access == null || resource == null || request == null || receiving == null
                || !receiving.valid() || dispatch == null) return Result.SOURCE_UNAVAILABLE;
        access.requireCurrent(resource, RECEIVING, request, receiving.stationId());
        var result = orders.currentForReceiving(access, request, view -> {
            if (view == null) return Result.SOURCE_UNAVAILABLE;
            access.requireCurrent(resource, RECEIVING, request, receiving.stationId());
            view.requireCurrent(resource);
            var source = view.result();
            Result comparison;
            if (source instanceof PickupRequestReads.Current current) {
                var snapshot = current.snapshot();
                if (!request.equals(snapshot.request())) comparison = Result.STALE_PICKUP;
                else if (!receiving.stationId().equals(snapshot.station().id())) comparison = Result.DIFFERENT_STATION;
                else comparison = compare(snapshot, receiving, dispatch.apply(snapshot), view, resource, pending);
            } else if (source instanceof PickupRequestReads.Cancelled cancelled && request.equals(cancelled.request())) {
                comparison = Result.STALE_PICKUP;
            } else {
                comparison = Result.SOURCE_UNAVAILABLE;
            }
            view.requireCurrent(resource);
            return comparison;
        });
        access.requireCurrent(resource, RECEIVING, request, receiving.stationId());
        return result == null ? Result.SOURCE_UNAVAILABLE : result;
    }

    private static Result compare(PickupRequestReads.Snapshot live, Receiving receiving, DispatchFacts facts,
                                  PickupRequestReads.View view, Object resource, PickupReceivingCommands.Scan pending) {
        if (facts == null || facts.selected() == null || facts.assignment() == null) return Result.SOURCE_UNAVAILABLE;
        // Snapshot equality binds the preparation/version, quote, shipment, slot, coverage,
        // Station version and full canonical parcel set, including a re-schedule at the same Site.
        var request = new Revision(live.request().id(), live.request().version());
        if (!live.equals(facts.selected()) || !request.equals(facts.assignment().request())
                || !live.booking().shipmentId().equals(facts.assignment().shipmentId())) return Result.STALE_PICKUP;
        var comparison = PickupInboundReconciliation.forConfirmation(receiving, facts.assignment(), live.parcels(),
                facts.proof(), facts.holders(), facts.scans());
        // Do not disclose label validity for an uncommitted proof, wrong clerk or a stale holder.
        // A partial set still needs each observed code checked before accepting another scan.
        if (comparison != Result.EXACT_SET && comparison != Result.MISSING_SCAN) return comparison;
        if (pending != null) {
            // The database issues the observation ID/time. Never simulate a persisted row to check a label.
            if (!facts.scans().isEmpty() || comparison != Result.MISSING_SCAN
                    || !live.parcels().contains(pending.parcel())) return Result.UNEXPECTED_SCAN;
            try {
                view.requireReceivingScan(resource, pending.parcel(), pending.barcode());
                return Result.SCAN_MATCH;
            } catch (IllegalArgumentException mismatch) {
                if (!"PICKUP_SCAN_MISMATCH".equals(mismatch.getMessage())) throw mismatch;
                return Result.UNEXPECTED_SCAN;
            }
        }
        for (var scan : facts.scans()) {
            if (scan.labelSha256() == null || !scan.labelSha256().matches("[0-9a-f]{64}")) return Result.SOURCE_UNAVAILABLE;
            try {
                view.requireRecordedReceivingScan(resource, scan.parcel(), scan.labelSha256());
                view.requireCurrent(resource);
            } catch (IllegalArgumentException mismatch) {
                if (!"PICKUP_SCAN_MISMATCH".equals(mismatch.getMessage())) throw mismatch;
                return Result.UNEXPECTED_SCAN;
            }
        }
        return comparison;
    }
}
