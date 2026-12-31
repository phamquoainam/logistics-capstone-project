package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupDispatcher;
import com.elogistic.backend.dispatch.api.PickupEligibility;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.View;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Per issued transaction. No client route, assignment authority or reusable session. */
final class PickupDispatchContext implements PickupEligibility {
    private final OperationsCoverageReads coverage;
    private final CarrierNetworkReads network;
    private final Supplier<Optional<Roster>> roster;

    PickupDispatchContext(OperationsCoverageReads coverage, CarrierNetworkReads network,
                          Supplier<Optional<Roster>> roster) {
        this.coverage = Objects.requireNonNull(coverage);
        this.network = Objects.requireNonNull(network);
        this.roster = Objects.requireNonNull(roster);
    }

    static PickupDispatcher dispatcher(OperationalStaffAdmission ops, OperationalStaffAdmission.Context issued) {
        ops.requireCurrent(issued);
        return new PickupDispatcher() {
            public UUID accountId() { ops.requireCurrent(issued); return issued.actor().accountId(); }
            public UUID sessionId() { ops.requireCurrent(issued); return issued.sessionId(); }
            public UUID requestId() { ops.requireCurrent(issued); return issued.requestId(); }
            public long securityVersion() { ops.requireCurrent(issued); return issued.actor().securityVersion(); }
            public void requireCurrent(Object resource) { ops.requireCurrent(issued, resource); }
            public void requirePickupCourier(Object resource, UUID courier) {
                requireCurrent(resource);
                ops.requirePickupCourier(issued, resource, courier);
                requireCurrent(resource);
            }
            @Override public Optional<String> pickupCourierDisplayName(Object resource, UUID courier) {
                requireCurrent(resource);
                var result = ops.pickupCourierDisplayName(issued, resource, courier);
                requireCurrent(resource);
                if (result == null) throw new IllegalStateException("PICKUP_CANDIDATES_UNAVAILABLE");
                return result;
            }
        };
    }

    @Override public Optional<Roster> currentRoster() { return roster.get(); }
    @Override public boolean continuousPickup() { return coverage.continuousPickup(); }

    private static void requireSelection(Object resource, View orders, Snapshot selected) {
        orders.requireCurrent(resource);
        if (!(orders.result() instanceof Current current) || !current.snapshot().equals(selected)) throw unavailable();
    }

    @Override public Coverage currentCoverage(Object resource, View orders, Snapshot selected) {
        requireSelection(resource, orders, selected);
        var booked = orders.bookedRoute(resource);
        if (booked == null || !selected.booking().equals(booked.booking())) throw unavailable();
        var route = new BookedService(booked.datasetVersion(), booked.serviceCode(),
                booked.originAreaCode(), booked.destinationAreaCode());
        var slot = selected.slot();
        class Booking implements OperationsCoverageReads.BookedPickupAccess, CarrierNetworkReads.Access {
            boolean open = true;
            public void requireNetworkFacts() { requireCurrent(resource); }
            public void requireCurrent(Object physical) {
                if (!open || physical != resource) throw unavailable();
                requireSelection(resource, orders, selected);
            }
            public void requireSlot(Object physical, BookedService service, UUID id, long version) {
                requireCurrent(physical);
                if (!route.equals(service) || !slot.ref().id().equals(id) || slot.ref().version() != version)
                    throw unavailable();
            }
        }
        var booking = new Booking();
        // Station admission already holds shared Network before CHANGE. Re-enter the same
        // Network lock only on new work so a replay does not need a still-open merchant slot.
        try {
            var result = coverage.withPickupNetwork(booking, route, slot.ref().id(), slot.ref().version(), locked -> {
                var decision = PickupSlotSelection.current(resource, locked, route, slot, network, booking,
                        continuousPickup());
                if (!decision.matches(selected)) throw unavailable();
                return new Coverage(selected.request(), decision.coverage(), decision.slot(), List.of(decision.station()),
                        continuousPickup());
            });
            booking.requireCurrent(resource);
            if (result == null || !booked.equals(orders.bookedRoute(resource))) throw unavailable();
            return result;
        } finally {
            booking.open = false;
        }
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_OFFER_UNAVAILABLE"); }
}
