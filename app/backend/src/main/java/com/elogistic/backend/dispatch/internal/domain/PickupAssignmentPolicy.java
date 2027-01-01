package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.PickupStationHours;
import java.time.Instant;
import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;
import java.util.UUID;

/** DSP-02. Compare server observations only. No admission, custody or storage authority. */
public final class PickupAssignmentPolicy {
    private PickupAssignmentPolicy() {}

    public enum Result {
        UNAVAILABLE, OUTSIDE_SCOPE, CANCELLED, ALREADY_ASSIGNED, STALE_SELECTION,
        SLOT_EXPIRED, DIFFERENT_STATION, COURIER_UNAVAILABLE, ELIGIBLE
    }

    /** Explicit request and Dispatch observations. An absent row does not establish an empty pool. */
    public enum RequestState { OPEN, CANCELLED, ASSIGNED, INELIGIBLE }
    public enum AssignmentState { NONE, ACTIVE }

    /** Issued only for a currently eligible Courier with availability for this exact slot. */
    public record Availability(UUID courierId, Ref station, Slot slot, int remaining) {}

    public record Current(String environment, boolean verifiedNonCodPickup, RequestState state,
                          AssignmentState assignment, Snapshot selection, Coverage coverage,
                          Availability availability, Instant serverNow) {}

    /** Called under the lock shared with cancellation and rescheduling. No state changes here. */
    public static Result currentForAssignment(PickupRequestReads orders, PickupRequestReads.Access access,
                                               Object resource, Snapshot selected, UUID station, UUID courier,
                                               java.util.function.Supplier<Current> dispatch,
                                               java.util.function.Supplier<SiteDetail> network) {
        return currentForAssignment(orders, access, resource, selected, station, courier, dispatch, network, false);
    }

    public static Result currentForAssignment(PickupRequestReads orders, PickupRequestReads.Access access,
                                               Object resource, Snapshot selected, UUID station, UUID courier,
                                               java.util.function.Supplier<Current> dispatch,
                                               java.util.function.Supplier<SiteDetail> network, boolean replacing) {
        if (orders == null || access == null || resource == null || selected == null || dispatch == null
                || network == null || !validId(station) || !validId(courier)) return Result.UNAVAILABLE;
        access.requireCurrent(resource, PickupRequestReads.Purpose.ASSIGNMENT, selected.request(), station);
        if (!station.equals(selected.station().id())) return Result.DIFFERENT_STATION;
        return orders.currentForAssignment(access, selected.request(), view -> {
            view.requireCurrent(resource);
            var request = view.result();
            Result result;
            if (request instanceof PickupRequestReads.Cancelled cancelled) {
                result = cancelled.request().id().equals(selected.request().id()) ? Result.CANCELLED : Result.STALE_SELECTION;
            } else if (request instanceof PickupRequestReads.Current live) {
                if (!selected.equals(live.snapshot())) result = Result.STALE_SELECTION;
                else {
                    var current = dispatch.get();
                    result = check(selected, station, courier, current, replacing);
                    if (result == Result.ELIGIBLE) {
                        var site = network.get();
                        if (site == null) result = Result.UNAVAILABLE;
                        else if (!station.equals(site.id()) || site.version() != selected.station().version())
                            result = Result.STALE_SELECTION;
                        else if (!coversSlot(selected, site, "TEST".equals(current.environment())
                                && current.coverage().continuousPickup()))
                            result = Result.OUTSIDE_SCOPE;
                    }
                }
            } else result = Result.UNAVAILABLE;
            view.requireCurrent(resource);
            access.requireCurrent(resource, PickupRequestReads.Purpose.ASSIGNMENT, selected.request(), station);
            return result;
        });
    }

    /** Re-read all inputs under the same resource locks through commit, including the first assignment. */
    static Result check(Snapshot selected, UUID admittedStation, UUID chosenCourier, Current current) {
        return check(selected, admittedStation, chosenCourier, current, false);
    }

    static Result check(Snapshot selected, UUID admittedStation, UUID chosenCourier, Current current, boolean replacing) {
        if (current == null || current.state() == null || current.serverNow() == null
                || selected == null || !validId(admittedStation) || !validId(chosenCourier))
            return Result.UNAVAILABLE;
        if (!("LOCAL".equals(current.environment()) || "TEST".equals(current.environment()))
                || !current.verifiedNonCodPickup()) return Result.OUTSIDE_SCOPE;
        if (!admittedStation.equals(selected.station().id())) return Result.DIFFERENT_STATION;
        if (current.selection() == null) return Result.UNAVAILABLE;
        if (!selected.request().id().equals(current.selection().request().id())) return Result.STALE_SELECTION;
        if (current.state() == RequestState.CANCELLED) return Result.CANCELLED;
        if (current.state() == RequestState.INELIGIBLE) return Result.OUTSIDE_SCOPE;
        if (replacing) {
            if (current.state() != RequestState.ASSIGNED || current.assignment() != AssignmentState.ACTIVE)
                return Result.STALE_SELECTION;
        } else {
            if (current.state() == RequestState.ASSIGNED || current.assignment() == AssignmentState.ACTIVE)
                return Result.ALREADY_ASSIGNED;
            if (current.state() != RequestState.OPEN || current.assignment() != AssignmentState.NONE)
                return Result.UNAVAILABLE;
        }
        var coverage = coverage(selected, current.coverage());
        if (coverage == Result.UNAVAILABLE) return coverage;
        if (!selected.equals(current.selection())) return Result.STALE_SELECTION;
        if (coverage != Result.ELIGIBLE) return coverage;
        if (!current.serverNow().isBefore(selected.slot().end())) return Result.SLOT_EXPIRED;
        var available = current.availability();
        if (available == null) return Result.UNAVAILABLE;
        if (!chosenCourier.equals(available.courierId()) || !selected.station().equals(available.station())
                || !selected.slot().equals(available.slot())) return Result.COURIER_UNAVAILABLE;
        return Result.ELIGIBLE;
    }

    public static Result coverage(Snapshot selected, Coverage coverage) {
        if (selected == null || coverage == null || coverage.activeStations().size() != 1
                || coverage.decision() == null || coverage.request() == null || coverage.slot() == null)
            return Result.UNAVAILABLE;
        if (!selected.request().equals(coverage.request()) || !selected.coverage().equals(coverage.decision())
                || !selected.slot().equals(coverage.slot())) return Result.STALE_SELECTION;
        return selected.station().equals(coverage.activeStations().getFirst())
                ? Result.ELIGIBLE : Result.DIFFERENT_STATION;
    }

    public static boolean coversSlot(Snapshot selected, SiteDetail site) {
        return coversSlot(selected, site, false);
    }

    public static boolean coversSlot(Snapshot selected, SiteDetail site, boolean continuousPickup) {
        return selected != null && site != null && selected.station().id().equals(site.id())
                && selected.station().version() == site.version()
                && selected.slot().zone().getId().equals(site.timezone())
                && PickupStationHours.covers(site, selected.slot().start(), selected.slot().end(), continuousPickup);
    }

    private static boolean validId(UUID id) { return id != null && !id.equals(new UUID(0, 0)); }
}
