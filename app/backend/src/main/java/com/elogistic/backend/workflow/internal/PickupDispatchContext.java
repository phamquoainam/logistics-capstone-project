package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupDispatcher;
import com.elogistic.backend.dispatch.api.PickupEligibility;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Per issued transaction. No client route, assignment authority or reusable session. */
final class PickupDispatchContext implements PickupEligibility {
    interface Booking extends OperationsCoverageReads.PickupAccess, CarrierNetworkReads.Access {
        /** Verified non-COD Pickup only. Bind the actual immutable route to the exact selection.
         * Retain private origin, service and scope verification through commit. */
        BookedService requireBookedService(Object resource, Snapshot selected);
    }

    private final Booking booking;
    private final OperationsCoverageReads coverage;
    private final CarrierNetworkReads network;
    private final Supplier<Optional<Roster>> roster;

    PickupDispatchContext(Booking booking, OperationsCoverageReads coverage, CarrierNetworkReads network,
                          Supplier<Optional<Roster>> roster) {
        this.booking = Objects.requireNonNull(booking);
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
        };
    }

    @Override public Optional<Roster> currentRoster() { return roster.get(); }

    @Override public boolean verifiedNonCodPickup(Object resource, Snapshot selected) {
        booking.requireCurrent(resource);
        return booking.requireBookedService(resource, selected) != null;
    }

    @Override public Coverage currentCoverage(Object resource, Snapshot selected) {
        booking.requireCurrent(resource);
        var route = booking.requireBookedService(resource, selected);
        if (route == null) throw unavailable();
        var slot = selected.slot();
        // Station admission already holds shared Network before CHANGE. Re-enter the same
        // Network lock only on new work so a replay does not need a still-open merchant slot.
        var result = coverage.withPickupNetwork(booking, route, slot.ref().id(), slot.ref().version(), locked -> {
            var decision = PickupSlotSelection.current(resource, locked, route, slot, network, booking);
            if (!decision.matches(selected)) throw unavailable();
            return new Coverage(selected.request(), decision.coverage(), decision.slot(), List.of(decision.station()));
        });
        booking.requireCurrent(resource);
        if (result == null || !route.equals(booking.requireBookedService(resource, selected))) throw unavailable();
        return result;
    }

    private static IllegalStateException unavailable() { return new IllegalStateException("PICKUP_OFFER_UNAVAILABLE"); }
}
