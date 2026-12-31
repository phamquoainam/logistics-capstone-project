package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads;
import com.elogistic.backend.dispatch.api.PickupAssignmentHistory;
import com.elogistic.backend.merchant.api.OperationsCoverageReads;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.BookedService;
import com.elogistic.backend.orders.api.FreshPickupBookings;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import com.elogistic.backend.orders.api.SenderPickupRequests;
import com.elogistic.backend.orders.api.SenderPickupRequests.*;
import com.elogistic.backend.pricing.api.PickupSelection;
import com.elogistic.backend.pricing.api.PilotQuoteFailure;
import com.elogistic.backend.pricing.api.PilotQuotes;
import java.sql.Connection;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Issued for one admitted Shipment. The latest request and the immutable quote are distinct. */
public final class PickupManagement {
    public record Status(long version, boolean cancelled, boolean changeAllowed,
                         Instant startsAt, Instant endsAt, String zoneId, Instant recordedAt,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                         PickupAssignmentHistory.Recovery recovery) {}
    public record ConsentReceipt(long version, String operation, Instant recordedAt) {}

    private final Thread thread = Thread.currentThread();
    private final PickupBookingWorkflow workflow;
    private final DataSource source;
    private final ConnectionHolder holder;
    private final Connection connection;
    private final SenderPickupRequests orders;
    private final PickupAssignmentHistory.Factory history;
    private final OperationsCoverageReads coverage;
    private final CarrierNetworkReads network;
    private final FreshPickupBookings vacancies;
    private final Sender sender;
    private final PickupSelection initial;
    private final BookedService service;
    private final Runnable admission;

    PickupManagement(PickupBookingWorkflow workflow, DataSource source, ConnectionHolder holder,
                     SenderPickupRequests orders, PickupAssignmentHistory.Factory history,
                     OperationsCoverageReads coverage, CarrierNetworkReads network, FreshPickupBookings vacancies,
                     Sender sender, PickupSelection initial, PilotQuotes.Route route, Runnable admission) {
        this.workflow = workflow;
        this.source = source;
        this.holder = holder;
        connection = holder.getConnection();
        this.orders = orders;
        this.history = history;
        this.coverage = coverage;
        this.network = network;
        this.vacancies = vacancies;
        this.sender = sender;
        this.initial = initial;
        this.service = new BookedService(route.datasetVersion(),initial.serviceCode(),
                route.originCode(),route.destinationCode());
        this.admission = admission;
    }

    public Status current() {
        var access = new Action(null);
        var state = orders.current(sender,access);
        var snapshot = state.latest().snapshot();
        boolean allowed = !state.cancelled() && access.canChange(state);
        access.requireLocked(holder,snapshot.request().id());
        var slot = snapshot.slot();
        return new Status(snapshot.request().version(),state.cancelled(),allowed,slot.start(),
                slot.end(),slot.zone().getId(),state.recordedAt(),
                allowed || state.cancelled() ? null : access.recovery(state));
    }

    public PickupBookingWorkflow.Schedule alternatives(long expected, int page) {
        var access = new Action(null);
        coverage.lockPickupNetwork(access,service,initial.environment());
        var state = orders.current(sender,access);
        var snapshot = state.latest().snapshot();
        if (state.cancelled() || snapshot.request().version()!=expected) throw stale();
        access.recoveryOnly = !access.canChange(state);
        if (access.recoveryOnly && access.recovery(state)==null) throw stale();
        return workflow.schedule(access,access,service,page,snapshot);
    }

    public ConsentReceipt consent(Command command) {
        if (command==null || command.operation()!=Operation.RESCHEDULE) throw denied();
        var access = new Action(command);
        coverage.lockPickupNetwork(access,service,initial.environment());
        var state = orders.current(sender,access);
        var current = state.latest().snapshot();
        if (state.cancelled() || current.request().version()!=command.expected()
                || access.canChange(state) || access.recovery(state)==null) throw stale();
        access.recoveryOnly = true;
        var next = access.replacement(holder,current);
        var recorded = access.lock.history(history,state.original())
                .consent(access.guard(current),current,next,sender.actor(),command.key());
        return new ConsentReceipt(command.expected(),"CONSENT",recorded);
    }

    public Receipt change(Command command) {
        if (command == null) throw denied();
        var access = new Action(command);
        if (command.operation()==Operation.RESCHEDULE)
            coverage.lockPickupNetwork(access,service,initial.environment());
        return orders.change(sender,access,command);
    }

    private final class Action implements Change, OperationsCoverageReads.ScheduleAccess,
            OperationsCoverageReads.PickupAccess, CarrierNetworkReads.Access {
        private final Command command;
        private PickupRequestLock lock;
        private boolean recoveryOnly;

        Action(Command command) { this.command = command; }
        @Override public boolean futureOnly() { return recoveryOnly; }

        @Override public void requireSender(Object resource, Sender actual) {
            if (thread!=Thread.currentThread() || resource!=holder || !sender.equals(actual)
                    || TransactionSynchronizationManager.getResource(source)!=holder
                    || !TransactionSynchronizationManager.isActualTransactionActive()
                    || !TransactionSynchronizationManager.isSynchronizationActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    || holder.isRollbackOnly() || holder.getConnection()!=connection) throw denied();
            admission.run();
        }

        @Override public void requireCurrent(Object resource) { requireSender(resource,sender); }
        @Override public void requireNetworkFacts() { requireCurrent(holder); }
        @Override public void requireService(Object resource, BookedService route) {
            requireCurrent(resource);
            if (!service.equals(route)) throw denied();
        }
        @Override public void requireSlot(Object resource, BookedService route, UUID slot, long version) {
            requireService(resource,route);
            if (command==null || !new Ref(slot,version).equals(command.slot())) throw denied();
        }

        @Override public void lock(Object resource, UUID id) {
            requireCurrent(resource);
            if (lock!=null) throw denied();
            lock = PickupRequestLock.acquire(source,resource,id,PickupRequestLock.Mode.CHANGE);
        }

        @Override public void requireLocked(Object resource, UUID id) {
            requireCurrent(resource);
            if (lock==null) throw denied();
            lock.requireCurrent(resource,id,PickupRequestLock.Mode.CHANGE);
        }

        boolean canChange(Locked state) {
            var original = state.original().snapshot();
            var latest = state.latest().snapshot();
            requireLocked(holder,latest.request().id());
            var route = state.route();
            if (!sender.booking().equals(route.booking()) || !sender.booking().equals(latest.booking())
                    || !initial.stationId().equals(latest.station().id())
                    || !original.slot().ref().equals(new Ref(initial.slotId(),initial.slotVersion()))
                    || !original.coverage().equals(new Ref(initial.coverageId(),initial.coverageVersion()))
                    || !original.station().equals(new Ref(initial.stationId(),initial.stationVersion()))
                    || !service.equals(new BookedService(route.datasetVersion(),route.serviceCode(),
                        route.originAreaCode(),route.destinationAreaCode()))) throw denied();
            var dispatch = lock.history(history,state.original());
            return PickupRequestChanges.beforeAssignment(latest.request(),state.latest(),dispatch,guard(latest));
        }

        PickupAssignmentHistory.Recovery recovery(Locked state) {
            var current = state.latest().snapshot();
            return lock.history(history,state.original()).recovery(guard(current),current);
        }

        PickupAssignmentHistory.Access guard(Snapshot latest) {
            return (resource,actual) -> {
                requireLocked(resource,latest.request().id());
                if (!latest.equals(actual)) throw denied();
            };
        }

        @Override public Snapshot authorize(Object resource, Locked state, Command actual) {
            var current = state.latest().snapshot();
            requireLocked(resource,current.request().id());
            if (command==null || !command.equals(actual) || state.cancelled()
                    || current.request().version()!=command.expected() || !canChange(state)) throw stale();
            if (command.operation()==Operation.CANCEL) {
                var next = new Ref(current.request().id(),Math.incrementExact(command.expected()));
                return new Snapshot(next,current.booking(),current.coverage(),current.station(),current.slot(),current.parcels());
            }
            return replacement(resource,current);
        }

        Snapshot replacement(Object resource, Snapshot current) {
            var ref = command.slot();
            return coverage.withPickupNetwork(this,service,ref.id(),ref.version(),locked -> {
                var proposed = locked.current(resource).slot();
                var slot = new Slot(ref,proposed.startsAt(),proposed.endsAt(),ZoneId.of(proposed.zone()));
                var decision = PickupSlotSelection.current(resource,locked,service,slot,network,this,
                        coverage.continuousPickup());
                var next = PickupRequestChanges.replacement(current,decision).orElseThrow(PickupManagement::stale);
                // A newer revision of the same slot already includes this request in its occupied seats.
                if (!current.slot().ref().id().equals(ref.id())) {
                    vacancies.requireVacancy(resource,ref,(physical,checked) -> {
                        requireLocked(physical,current.request().id());
                        requireSlot(physical,service,checked.id(),checked.version());
                    });
                }
                return next;
            });
        }
    }

    static PilotQuoteFailure denied() {
        return new PilotQuoteFailure(PilotQuoteFailure.Code.RESOURCE_NOT_FOUND);
    }
    private static IllegalStateException stale() { return new IllegalStateException("PICKUP_STALE"); }
}
