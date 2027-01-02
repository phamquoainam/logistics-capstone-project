package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.HandbackStations;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence.SuccessorStation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.ExpiredSuccessor;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * BC-077 TEST. Call inside Dispatch's live handback admission, after failure
 * commit. Orders resolves the retained failure and owns the disposition.
 * Only the original server selection and original request key may be replayed.
 * This never confirms possession, records a Station receipt or moves a parcel.
 */
public final class CourierHandbackRequests {
    private final HandbackStations stations;
    private final FailedDeliveryCommands orders;
    private final CourierFailureAdmission.BookingCheck booking;

    public CourierHandbackRequests(String environment, HandbackStations stations, FailedDeliveryCommands orders,
                                   CourierFailureAdmission.BookingCheck booking) {
        if (!"TEST".equals(environment)) throw new ScopeChanged();
        this.stations = Objects.requireNonNull(stations);
        this.orders = Objects.requireNonNull(orders);
        this.booking = Objects.requireNonNull(booking);
    }

    /** Reuse the Booking mode guard inside the native confirmation transaction.
     * Dispatch supplies the current scope and checks possession inside verify. */
    public void requireNonCod(CourierAccess actor, Object resource, Release release, Runnable current, Runnable verify) {
        CourierFailureAdmission.verifyNonCod(booking, "TEST", actor, resource, release, current, verify);
    }

    List<Binding> group(CourierAccess actor, Object resource, Release release, Runnable current, Runnable verify) {
        return CourierFailureAdmission.failureGroup(booking, actor, resource, release, current, verify);
    }

    void verifyReceipt(Object resource, HandbackStations.Assignments scope, FailedDeliveryReads.Access proof,
                       Designation receipt) {
        stations.with(scope, issued -> {
            for (var item : receipt.items()) {
                proof.requireCurrent(resource, item.release());
                if (!receipt.station().equals(issued.requireAssignedStation(resource, item.release(),
                        item.attempt(), item.history()))) throw new ScopeChanged();
            }
            issued.requireReceivingStation(resource, receipt.station());
            return receipt;
        });
    }

    /** An approved reattempt that expired without a second attempt. The caller supplies the
     * server-resolved original and its current history, never a replacement assignment. */
    public Designation requestExpired(CourierAccess actor, Object resource, HandbackStations.Assignments assignments,
                                      UUID originalKey, Expected expected) {
        if (actor == null || resource == null || assignments == null || originalKey == null
                || originalKey.equals(new UUID(0, 0)) || expected == null || expected.attempt().version() != 1
                || expected.history().version() != 3) throw new ScopeChanged();
        var release = expected.release();
        var original = new Item(release, expected.attempt(), new Revision(expected.history().id(), 2));
        var thread = Thread.currentThread();
        class Bound implements HandbackStations.Assignments {
            boolean live = true;
            SuccessorStation resolved;
            ExpiredSuccessor verified;

            public void requireCurrent(Object actual) {
                if (!live || actual != resource || thread != Thread.currentThread()) throw new ScopeChanged();
                actor.requireCurrent(resource);
                if (!release.courierId().equals(actor.accountId())) throw new ScopeChanged();
                assignments.requireCurrent(resource);
            }

            public Revision requireAssignedStation(Object actual, Release load, Revision attempt, Revision history) {
                throw new ScopeChanged();
            }

            @Override public SuccessorStation requireExpiredStation(Object actual, Item item,
                                                                     Revision approval, Revision history) {
                requireCurrent(actual);
                if (!original.equals(item) || !expected.history().equals(history) || approval == null
                        || approval.version() != 3 || resolved != null) throw new ScopeChanged();
                requireNonCod(actor, resource, release, () -> requireCurrent(actual), () -> {
                    if (resolved != null) throw new ScopeChanged();
                    resolved = assignments.requireExpiredStation(actual, item, approval, history);
                    if (resolved == null) throw new ScopeChanged();
                    // Reuse the Orders invariant for the original and the one-item successor.
                    verified = new ExpiredSuccessor(item, approval, new Item(resolved.effective(), item.attempt(), history));
                });
                return resolved;
            }
        }
        var proof = new Bound();
        try {
            proof.requireCurrent(resource);
            return stations.with(proof, issued -> {
                var result = orders.requestExpired(issued, originalKey, expected);
                proof.requireCurrent(resource);
                var resolved = proof.resolved;
                if (resolved == null || proof.verified == null || result == null || result.request().version() != 1
                        || !result.station().equals(resolved.station())
                        || !result.items().equals(List.of(proof.verified.effective())))
                    throw new ScopeChanged();
                return result;
            });
        } finally { proof.live = false; }
    }

    public Designation request(CourierAccess actor, Object resource, HandbackStations.Assignments assignments,
                               UUID originalKey, List<Expected> original) {
        if (actor == null || resource == null || assignments == null || originalKey == null
                || originalKey.equals(new UUID(0, 0)) || original == null || original.isEmpty()) throw new ScopeChanged();
        actor.requireCurrent(resource);
        var input = List.copyOf(original);
        var shipment = input.getFirst().release().binding().shipmentId();
        var courier = actor.accountId();
        var remaining = new HashMap<Binding, Expected>();
        var expectedItems = input.stream().map(line -> {
            var release = line.release();
            var history = line.history();
            if (!release.courierId().equals(courier) || !release.binding().shipmentId().equals(shipment)
                    || line.attempt().version() != 1 || (history.version() != 2 && history.version() != 4)
                    || remaining.put(release.binding(), line) != null) throw new ScopeChanged();
            return new Item(release, line.attempt(), new Revision(history.id(), history.version() + 1));
        }).toList();

        var thread = Thread.currentThread();
        class Bound implements HandbackStations.Assignments {
            boolean live = true;
            Revision station;
            Boolean replay;

            public void requireCurrent(Object actual) {
                if (!live || thread != Thread.currentThread() || actual != resource) throw new ScopeChanged();
                actor.requireCurrent(resource);
                if (!courier.equals(actor.accountId())) throw new ScopeChanged();
                assignments.requireCurrent(resource);
            }

            public Revision requireAssignedStation(Object actual, Release release, Revision attempt, Revision history) {
                requireCurrent(actual);
                var before = remaining.remove(release.binding());
                if (before == null || !before.release().equals(release) || !before.attempt().equals(attempt)
                        || !before.history().id().equals(history.id())) throw new ScopeChanged();
                // Orders checks the original key and pre-command set first. An existing
                // request projects the post-decision history for every member.
                boolean recorded = history.version() == before.history().version() + 1;
                if ((!recorded && !history.equals(before.history())) || (replay != null && replay != recorded))
                    throw new ScopeChanged();
                replay = recorded;
                var group = group(actor, resource, release,
                        () -> requireCurrent(actual), () -> {
                            var effective = assignments.requireAssignedStation(actual, release, attempt, history);
                            if (effective == null || station != null && !station.equals(effective)) throw new ScopeChanged();
                            station = effective;
                        });
                if (group.size() > 1 && (group.size() != input.size() || input.stream().anyMatch(line ->
                        !group.contains(line.release().binding()) || !release.assignment().equals(line.release().assignment())
                        || !release.movementId().equals(line.release().movementId())))) throw new ScopeChanged();
                return station;
            }
        }
        var proof = new Bound();
        try {
            proof.requireCurrent(resource);
            return stations.with(proof, issued -> {
                var result = orders.request(issued, originalKey, input);
                proof.requireCurrent(resource);
                if (!remaining.isEmpty() || result == null || result.request().version() != 1
                        || !result.equals(new Designation(result.request(), proof.station, shipment, courier, expectedItems)))
                    throw new ScopeChanged();
                return result;
            });
        } finally { proof.live = false; }
    }
}
