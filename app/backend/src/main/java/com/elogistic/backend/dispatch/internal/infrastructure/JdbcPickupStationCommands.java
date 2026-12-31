package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory.Exclusive;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment;
import com.elogistic.backend.dispatch.internal.application.FirstPickupAssignment.Choice;
import com.elogistic.backend.dispatch.internal.application.PickupCollection;
import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope.Operation;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy;
import com.elogistic.backend.dispatch.internal.domain.PickupAssignmentPolicy.Availability;
import com.elogistic.backend.dispatch.api.PickupEligibility.Coverage;
import com.elogistic.backend.orders.api.PickupRequestReads;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;

/** L010 in the caller's live Identity transaction. Only expose results after commit. */
public final class JdbcPickupStationCommands implements CourierPickupReads, CourierPickupCommands {
    private final String environment;
    private final JdbcStationReceivingScope stations;
    private final PickupAssignmentHistory.Change change;
    private final PickupRequestReads orders;
    private final CarrierNetworkReads network;
    private final PickupEligibility eligibility;
    private final JdbcPickupCourierSchedule schedule;
    private final JdbcPickupAssignments assignments;
    private final JdbcPickupCollection collection;
    private final JdbcPickupTask task;

    public JdbcPickupStationCommands(DataSource source, String environment, Supplier<Optional<String>> policy,
                                     PickupAssignmentHistory.Change change, PickupRequestReads orders,
                                     CarrierNetworkReads network, PickupEligibility eligibility) {
        this.environment = environment;
        this.change = Objects.requireNonNull(change);
        this.orders = Objects.requireNonNull(orders);
        this.network = Objects.requireNonNull(network);
        this.eligibility = Objects.requireNonNull(eligibility);
        schedule = new JdbcPickupCourierSchedule(source, environment, eligibility);
        stations = new JdbcStationReceivingScope(source, environment, () -> false,
                () -> policy.get().filter(s -> !s.isBlank()).isPresent());
        assignments = new JdbcPickupAssignments(source, environment, policy);
        collection = new JdbcPickupCollection(source, environment, policy);
        task = new JdbcPickupTask(source, environment, stations, orders, policy);
    }

    @Override public Page list(DeliveryAssignments.CourierAccess access, UUID after, int limit) {
        return task.list(access, after, limit);
    }

    @Override public Detail detail(DeliveryAssignments.CourierAccess access, UUID assignmentId) {
        return task.detail(access, assignmentId);
    }

    public FirstPickupAssignment.Receipt assign(LinehaulHandover.OpsAccess ops, Ref station, Ref request,
                                                UUID courier, UUID key) {
        return dispatcher(ops, station, request, courier, null, a ->
                assignments.submit(orders, a.load.first, a.session.lock, a, key, a.choice));
    }

    public FirstPickupAssignment.Lookup recoverAssignment(LinehaulHandover.OpsAccess ops, Ref station, Ref request,
                                                          UUID courier, UUID key) {
        return dispatcher(ops, station, request, courier, null, a ->
                assignments.recover(a.load.first, a.session.lock, a, key, a.choice));
    }

    public FirstPickupAssignment.Lookup resolve(PickupDispatcher ops, PickupAssignmentCommands.Selection target,
                                                boolean submit) {
        return dispatcher(ops, target.station(), target.request(), target.courierId(), target.replacement(),
                a -> submit ? assignments.submit(orders, a.load.first, a.session.lock, a, target.operationKey(), a.choice)
                        : assignments.recover(a.load.first, a.session.lock, a, target.operationKey(), a.choice));
    }

    @Override public CommandReceipt execute(DeliveryAssignments.CourierAccess access, Ref assignment, UUID key,
                                            Command command) {
        return courier(access, task.locate(access, assignment.id()), assignment, false, a -> project(collection.submit(
                orders, a.load.first, a.load.selected, a.session.lock, a, key, assignment, command)));
    }

    @Override public CommandReceipt lookup(DeliveryAssignments.CourierAccess access, UUID id, UUID key) {
        var locator = task.locate(access, id, true);
        var resolution = courier(access, locator, locator.assignment(), true, a -> collection.recover(
                a.load.first, a.load.selected, a.session.lock, a, key, locator.assignment()));
        if (resolution instanceof PickupCommandHistory.Original saved) return project(saved.receipt());
        if (resolution == PickupCommandHistory.Status.UNUSED) throw new NotFound();
        if (resolution == PickupCommandHistory.Status.CONFLICT) throw new Rejected(Code.IDEMPOTENCY_CONFLICT);
        throw new IllegalStateException("PICKUP_COMMAND_UNAVAILABLE");
    }

    static CommandReceipt project(PickupCommandHistory.Receipt saved) {
        var ref = saved.target().assignment();
        return switch (saved.outcome()) {
            case PickupCommandHistory.Scanned scan -> new CommandReceipt(saved.key(), ref.id(), ref.version(),
                    Kind.SCAN, saved.recordedAt(), scan.scanId(), scan.parcel().parcelId(), null);
            case PickupCommandHistory.Collected collected -> new CommandReceipt(saved.key(), ref.id(), ref.version(),
                    Kind.COLLECT, saved.recordedAt(), null, null, null);
            case PickupCommandHistory.Failed failed -> new CommandReceipt(saved.key(), ref.id(), ref.version(),
                    Kind.FAIL, saved.recordedAt(), null, null, failed.reason());
        };
    }

    private <T> T dispatcher(LinehaulHandover.OpsAccess ops, Ref station, Ref request, UUID courier,
                             PickupAssignmentCommands.Replacement replacement,
                             Function<Dispatcher,T> work) {
        var op = Operation.PICKUP_ASSIGNMENT_WRITE;
        return stations.operations(ops, station.id(), op, (resource, actor, scope) -> {
            var session = session(ops, resource, actor, scope, op, station, request, Purpose.ASSIGNMENT);
            return orders.currentForAssignment(session, request, view -> {
                view.requireCurrent(resource);
                if (view.result() == Unavailable.STALE)
                    throw new PickupAssignmentCommands.Rejected(PickupAssignmentCommands.Code.PRECONDITION_STALE);
                if (view.result() instanceof Cancelled)
                    throw new PickupAssignmentCommands.Rejected(PickupAssignmentCommands.Code.STATE_CONFLICT);
                if (!(view.result() instanceof Current)) throw new IllegalStateException("PICKUP_ASSIGNMENT_UNAVAILABLE");
                var load = Load.resolve(view, resource, station, request);
                var choice = new Choice(actor, station.id(), courier, load.selected.snapshot(), replacement);
                var result = work.apply(new Dispatcher(session, load, choice));
                view.requireCurrent(resource);
                return result;
            });
        });
    }

    private <T> T courier(DeliveryAssignments.CourierAccess access, JdbcPickupTask.Locator locator,
                          Ref assignment, boolean recovery, Function<Courier,T> work) {
        var op = Operation.PICKUP_TASK_CONFIRM;
        return stations.pickupTask(access, locator.station().id(), op, (resource, actor, scope) -> {
            var session = session(access, resource, actor, scope, op, locator.station(), locator.request(), Purpose.COLLECTION);
            locator.require(actor, locator.assignment(), task.locate(access, assignment.id(), recovery));
            if (!locator.assignment().equals(assignment)) throw new Rejected(Code.PRECONDITION_STALE);
            return orders.currentForCollection(session, locator.request(), view -> {
                var load = Load.resolve(view, resource, locator.station(), locator.request());
                locator.requireLoad(environment, load.selected.snapshot());
                var result = work.apply(new Courier(session, load, assignment));
                view.requireCurrent(resource);
                return result;
            });
        });
    }

    /** Never use the original slot for a rescheduled action or a later revision for BOOK. */
    record Load(Current first, Current selected, View orders) {
        // Current is issued only for an explicitly booked non-COD Pickup. Recheck it
        // inside this callback, independently of the Merchant slot decision.
        boolean verifiedNonCodPickup(Object resource, Snapshot expected) {
            orders.requireCurrent(resource);
            return orders.result() instanceof Current live && selected.snapshot().equals(live.snapshot())
                    && selected.snapshot().equals(expected);
        }

        static Load resolve(View view, Object resource, Ref station, Ref request) {
            view.requireCurrent(resource);
            if (!(view.result() instanceof Current selected)) throw new ScopeChanged();
            var now = selected.snapshot();
            if (!request.equals(now.request()) || !station.equals(now.station())) throw new ScopeChanged();
            var first = view.originalBooking(resource);
            view.requireCurrent(resource);
            if (first == null) throw new ScopeChanged();
            var booked = first.snapshot();
            if (!new Ref(request.id(), 1).equals(booked.request()) || !station.id().equals(booked.station().id())
                    || !now.booking().equals(booked.booking()) || !now.parcels().equals(booked.parcels())
                    || request.version() == 1 && !now.equals(booked)) throw new ScopeChanged();
            return new Load(first, selected, view);
        }
    }

    private Session session(CourierSites.Access access, Object resource, UUID actor, StationReceivingScope scope,
                            Operation op, Ref station, Ref request, Purpose purpose) {
        scope.require(op, actor, station.id(), station.version());
        var lock = change.acquire(resource, request.id());
        var session = new Session(access, resource, actor, scope, op, station, request, purpose, lock);
        session.check(resource);
        return session;
    }

    private record Session(CourierSites.Access access, Object resource, UUID actor, StationReceivingScope scope,
                           Operation op, Ref station, Ref request, Purpose purpose, Exclusive lock)
            implements PickupRequestReads.Access {
        void check(Object physical) {
            if (physical != resource || lock.requireLocked(request.id()) != resource) throw new ScopeChanged();
            access.requireCurrent(physical);
            if (!actor.equals(access.accountId())) throw new ScopeChanged();
            scope.require(op, actor, station.id(), station.version());
        }

        public void requireCurrent(Object physical, Purpose action, Ref revision, UUID site) {
            if (action != purpose || !request.equals(revision) || !station.id().equals(site)) throw new ScopeChanged();
            check(physical);
        }
    }

    private abstract class Admitted implements PickupRequestReads.Access {
        final Session session;
        final Load load;
        Admitted(Session session, Load load) { this.session = session; this.load = load; }
        public void requireCurrent(Object physical, Purpose action, Ref request, UUID site) {
            session.requireCurrent(physical, action, request, site);
        }
        SiteDetail station(Object resource) {
            return network.site(() -> session.check(resource), session.station.id());
        }
    }

    private final class Dispatcher extends Admitted implements JdbcPickupAssignments.Admission {
        final Choice choice;
        Dispatcher(Session session, Load load, Choice choice) {
            super(session, load);
            this.choice = choice;
        }
        public void requireDispatcher(Object resource, String env, Choice target) {
            if (!environment.equals(env) || !choice.equals(target)) throw new ScopeChanged();
            session.check(resource);
        }
        public boolean verifiedNonCodPickup(Object resource, Choice target) {
            requireDispatcher(resource, environment, target);
            return load.verifiedNonCodPickup(resource, choice.selected());
        }
        public Coverage currentCoverage(Object resource, Choice target) {
            requireDispatcher(resource, environment, target);
            return eligibility.currentCoverage(resource, load.orders, choice.selected());
        }
        public Availability currentCourier(Object resource, Choice target) {
            requireDispatcher(resource, environment, target);
            stations.requirePickupCourier(resource, session.scope(), session.access(), session.station().id(),
                    session.station().version(), choice.courier());
            return schedule.current(resource, choice, orders, () -> requireDispatcher(resource, environment, choice));
        }
        public SiteDetail currentStation(Object resource, Choice target) {
            requireDispatcher(resource, environment, target);
            return station(resource);
        }
    }

    private final class Courier extends Admitted implements JdbcPickupCollection.Admission {
        private final Ref assignment;
        private boolean verified;
        Courier(Session session, Load load, Ref assignment) {
            super(session, load);
            this.assignment = assignment;
        }
        public UUID requireCommand(Object resource, String env, Ref station, Ref request, Ref target) {
            if (!environment.equals(env) || !session.station.equals(station) || !assignment.equals(target))
                throw new ScopeChanged();
            requireCurrent(resource, Purpose.COLLECTION, request, station.id());
            return session.actor;
        }
        public void requireOpen(Object resource, PickupCollection.Target target, Snapshot selected) {
            if (!target.courier().equals(requireCommand(resource, environment, target.station(),
                    target.request(), target.assignment())) || !load.selected.snapshot().equals(selected))
                throw new ScopeChanged();
            // These issuers retain locks and private commit checks across repeated scan checks.
            if (!verified) {
                if (!load.verifiedNonCodPickup(resource, selected)
                        || PickupAssignmentPolicy.coverage(selected, eligibility.currentCoverage(resource, load.orders, selected))
                            != PickupAssignmentPolicy.Result.ELIGIBLE
                        || !PickupAssignmentPolicy.coversSlot(selected, station(resource), "TEST".equals(environment)
                            && eligibility.continuousPickup())) throw new ScopeChanged();
                session.check(resource);
                verified = true;
            }
        }
    }
}
