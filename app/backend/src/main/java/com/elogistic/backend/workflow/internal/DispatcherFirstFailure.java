package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Result;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.FirstFailureReads;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Objects;
import java.util.UUID;

/** Resolve the original release inside the admission. Never accept Orders evidence from a client. */
public final class DispatcherFirstFailure {
    private final OperationalStaffAdmission identity;
    private final DeliveryReattempts.Originals assignments;
    private final FirstFailureReads orders;
    private final DispatcherReattemptCommands commands;

    public DispatcherFirstFailure(OperationalStaffAdmission identity, DeliveryReattempts.Originals assignments,
                                  FirstFailureReads orders, DispatcherReattemptCommands commands) {
        this.identity = Objects.requireNonNull(identity);
        this.assignments = Objects.requireNonNull(assignments);
        this.orders = Objects.requireNonNull(orders);
        this.commands = Objects.requireNonNull(commands);
    }

    public Result submit(Context actor, UUID site, Binding binding, Revision assignment, UUID key) {
        return run(actor, site, binding, assignment, key, false);
    }

    public Result recover(Context actor, UUID site, Binding binding, Revision assignment, UUID key) {
        return run(actor, site, binding, assignment, key, true);
    }

    private Result run(Context actor, UUID site, Binding binding, Revision assignment, UUID key, boolean recovery) {
        identity.requireCurrent(actor);
        class Admission implements DeliveryAssignments.OpsAccess {
            private final Thread thread = Thread.currentThread();
            private boolean active = true;
            private Object holder;
            private DeliveryAssignments.View view;
            private boolean authorized;
            private Result result;
            private boolean started;
            private boolean recordedLookup;

            void current() {
                if (!active || thread != Thread.currentThread()) throw new ScopeChanged();
                if (holder == null) identity.requireCurrent(actor);
                else identity.requireCurrent(actor, holder);
            }

            public void requireCurrent(Object resource) {
                current();
                if (resource == null || (holder != null && holder != resource)) throw new ScopeChanged();
                identity.requireCurrent(actor, resource);
                holder = resource;
            }
            public UUID accountId() { current(); return actor.actor().accountId(); }
            public UUID requestId() { current(); return actor.requestId(); }
            public UUID sessionId() { current(); return actor.sessionId(); }
            public long securityVersion() { current(); return actor.actor().securityVersion(); }

            private void requireOriginal(Object resource, UUID station, Binding parcel, Revision reference,
                                         UUID command, boolean recorded) {
                requireCurrent(resource);
                if (view == null || !site.equals(station) || !binding.equals(parcel)
                        || !assignment.equals(reference) || !key.equals(command) || recordedLookup != recorded)
                    throw new ScopeChanged();
                view.requireCurrent(holder);
                view.requireAssigned(binding);
                authorized = true;
            }

            Result apply(FirstFailureReads.Original original) {
                current();
                if (started || !authorized || view == null || original == null) throw new ScopeChanged();
                started = true;
                requireOriginal(holder, site, binding, assignment, key, recordedLookup);
                var expected = original.expected();
                var release = expected.release();
                var load = view.assignment();
                if (!binding.equals(release.binding()) || !assignment.equals(release.assignment())
                        || !load.courierId().equals(release.courierId())
                        || !load.items().contains(new DeliveryAssignments.Item(binding, release.custodyVersion() - 1)))
                    throw new ScopeChanged();
                var request = new DeliveryReattempts.Request(release, original.releaseOperationId(),
                        expected.attempt(), expected.history());
                result = recordedLookup ? commands.recover(actor, site, key, request) : commands.submit(actor, site, key, request);
                return result;
            }

            Result resolve(DeliveryAssignments.View original, DeliveryReattempts.Lookup lookup) {
                current();
                if (holder == null || view != null || started) throw new ScopeChanged();
                original.requireCurrent(holder);
                var load = original.assignment();
                if (!load.id().equals(assignment.id()) || !load.siteId().equals(site)
                        || load.version() != assignment.version() || load.state() != DeliveryAssignments.State.ASSIGNED)
                    throw new ScopeChanged();
                original.requireAssigned(binding);
                if (lookup == null) throw new ScopeChanged();
                if (recovery && lookup != DeliveryReattempts.Lookup.RECORDED)
                    throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.RESOURCE_NOT_FOUND);
                recordedLookup = lookup == DeliveryReattempts.Lookup.RECORDED;
                view = original;
                var proof = new FirstFailureReads.Access() {
                    public UUID actorId() {
                        if (view == null) throw new ScopeChanged();
                        return accountId();
                    }

                    public void requireOriginal(Object resource, UUID station, Binding parcel, Revision reference,
                                                UUID command, boolean recorded) {
                        Admission.this.requireOriginal(resource, station, parcel, reference, command, recorded);
                    }
                };
                try {
                    var value = recordedLookup
                            ? orders.withRecorded(proof, site, binding, assignment, key, this::apply)
                            : orders.withCandidate(proof, site, binding, assignment, key, this::apply);
                    if (result == null || value != result) throw new ScopeChanged();
                    requireOriginal(holder, site, binding, assignment, key, recordedLookup);
                    return value;
                } finally {
                    view = null;
                }
            }
        }
        var access = new Admission();
        try {
            var value = assignments.withOriginal(access, site, key, binding, assignment, access::resolve);
            access.current();
            if (value == null || value != access.result) throw new ScopeChanged();
            return value;
        } finally {
            access.active = false;
        }
    }
}
