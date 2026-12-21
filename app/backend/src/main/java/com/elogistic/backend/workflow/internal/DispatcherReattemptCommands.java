package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Result;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.dispatch.api.DeliveryReattempts.Request;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission;
import com.elogistic.backend.identity.api.staff.OperationalStaffAdmission.Context;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** CUR-07. Only server-resolved requests. Dispatch locks the command and Station grants
 * before calling Orders. V94 checks the original release, non-COD and holder at commit.
 * Identity, Dispatch and Orders retain their own private transaction checks. */
public final class DispatcherReattemptCommands {
    private final OperationalStaffAdmission identity;
    private final DeliveryReattempts dispatch;
    private final FailedDeliveryCommands orders;

    public DispatcherReattemptCommands(String environment, OperationalStaffAdmission identity,
                                       DeliveryReattempts dispatch, FailedDeliveryCommands orders) {
        if (!"LOCAL".equals(environment) && !"TEST".equals(environment)) throw new ScopeChanged();
        this.identity = Objects.requireNonNull(identity);
        this.dispatch = Objects.requireNonNull(dispatch);
        this.orders = Objects.requireNonNull(orders);
    }

    public Result submit(Context actor, UUID site, UUID key, Request original) {
        var proof = new Write(actor, site, key, original);
        try {
            return proof.checked(dispatch.submit(proof, site, key, original));
        } finally {
            proof.active = false;
        }
    }

    public Result recover(Context actor, UUID site, UUID key, Request original) {
        var proof = new Access(actor, site, key, original);
        try {
            return proof.checked(dispatch.recover(proof, site, key, original));
        } finally {
            proof.active = false;
        }
    }

    private class Access implements DeliveryReattempts.Access {
        final Context actor;
        final UUID site, key;
        final Request input;
        private final Thread thread = Thread.currentThread();
        private Object holder;
        boolean active = true;
        boolean approved;
        private boolean receipt;
        boolean started;

        Access(Context actor, UUID site, UUID key, Request input) {
            identity.requireCurrent(actor);
            this.actor = Objects.requireNonNull(actor);
            this.site = Objects.requireNonNull(site);
            this.key = Objects.requireNonNull(key);
            this.input = Objects.requireNonNull(input);
        }

        private void current() {
            if (Thread.currentThread() != thread || !active) throw new ScopeChanged();
            if (holder == null) identity.requireCurrent(actor);
            else identity.requireCurrent(actor, holder);
        }

        public UUID accountId() { current(); return actor.actor().accountId(); }
        public UUID sessionId() { current(); return actor.sessionId(); }
        public long securityVersion() { current(); return actor.actor().securityVersion(); }
        public UUID requestId() { current(); return actor.requestId(); }

        public void requireCurrent(Object resource) {
            if (Thread.currentThread() != thread || !active || resource == null
                    || (holder != null && holder != resource)) throw new ScopeChanged();
            identity.requireCurrent(actor, resource);
            holder = resource;
        }

        final void bind(Object resource, UUID station, UUID command, Request original) {
            requireCurrent(resource);
            if (approved || receipt || !site.equals(station) || !key.equals(command) || !input.equals(original))
                throw new ScopeChanged();
        }

        public void requireReceipt(Object resource, UUID station, UUID command, Request original) {
            if (started) throw new ScopeChanged();
            bind(resource, station, command, original);
            receipt = true;
        }

        final Result checked(Result result) {
            current();
            if (approved == receipt || result == null || result.receipt() == null || result.assignment() == null)
                throw new ScopeChanged();
            var next = result.assignment();
            var saved = result.receipt();
            var release = input.release();
            if (saved.replayed() != receipt || !key.equals(saved.operationKey())
                    || saved.operation() != DeliveryAssignments.Operation.CREATE || saved.committedVersion() != 1
                    || saved.id() == null || saved.committedAt() == null || !next.id().equals(saved.assignmentId())
                    || next.id().equals(release.assignment().id()) || next.version() != 1
                    || next.state() != DeliveryAssignments.State.ASSIGNED || !site.equals(next.siteId())
                    || !release.courierId().equals(next.courierId())
                    || !next.items().equals(List.of(new DeliveryAssignments.Item(release.binding(), release.custodyVersion()))))
                throw new ScopeChanged();
            return result;
        }
    }

    private final class Write extends Access implements DeliveryReattempts.Approval {
        Write(Context actor, UUID site, UUID key, Request input) { super(actor, site, key, input); }

        public Revision approve(Object resource, UUID station, UUID command, Request original) {
            bind(resource, station, command, original);
            if (started) throw new ScopeChanged();
            started = true;
            class Decision implements FailedDeliveryCommands.Dispatcher {
                boolean open = true;
                boolean verified;

                public UUID actorId() {
                    if (!open) throw new ScopeChanged();
                    return accountId();
                }

                public void requireCurrent(Object actual, Release release) {
                    if (!open || !input.release().equals(release)) throw new ScopeChanged();
                    Write.this.requireCurrent(actual);
                }

                public void requireApproval(Object actual, Release release, Revision attempt) {
                    requireCurrent(actual, release);
                    if (!input.attempt().equals(attempt)) throw new ScopeChanged();
                    verified = true;
                }

                public void requireReceipt(Object actual, Release release, UUID k) { throw new ScopeChanged(); }
                public void requireLineage(Object actual, Release root, Release release, Revision prior) {
                    throw new ScopeChanged();
                }
            }
            var proof = new Decision();
            try {
                var decision = orders.approveReattempt(proof, key,
                        new Expected(input.release(), input.attempt(), input.history()));
                bind(resource, station, command, original);
                if (!proof.verified || decision == null || decision.version() != 3) throw new ScopeChanged();
                approved = true;
                return decision;
            } finally {
                proof.open = false;
            }
        }
    }
}
