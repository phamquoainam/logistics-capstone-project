package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.dispatch.api.CourierSites.ScopeChanged;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.CourierAccess;
import com.elogistic.backend.dispatch.api.DeliveryFailureAccess;
import com.elogistic.backend.dispatch.api.DeliveryReattempts;
import com.elogistic.backend.orders.api.FailedDeliveryCommands;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Authority;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.FailureInput;
import com.elogistic.backend.orders.api.FailedDeliveryCommands.Receipt;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * BC-074. Compose inside an issued native transaction only. The owning proof
 * retains non-COD, terminal, restriction, POD and original Release checks.
 * Neither the proof, site nor a successor request may come from the client.
 */
public final class CourierFailureCommands {
    private final FailedDeliveryCommands orders;
    private final DeliveryFailureAccess access;
    private final DeliveryFailureAccess.Recorded recorded;
    private final Supplied supplied;

    @FunctionalInterface
    private interface Supplied {
        void requireSuccessor(CourierAccess actor, Object resource, UUID station,
                              DeliveryReattempts.Request original, Release effective, Revision decision);
    }

    public CourierFailureCommands(FailedDeliveryCommands orders, DeliveryFailureAccess access,
                                  DeliveryReattempts reattempts) {
        this.orders = Objects.requireNonNull(orders);
        this.access = Objects.requireNonNull(access);
        this.recorded = reattempts::requireRecordedSuccessor;
        this.supplied = reattempts::requireSuccessor;
    }

    CourierFailureCommands(FailedDeliveryCommands orders, DeliveryFailureAccess.Reporting reporting) {
        this.orders = Objects.requireNonNull(orders);
        this.access = reporting.access();
        this.recorded = reporting.recorded();
        this.supplied = (actor, resource, station, original, effective, decision) -> { throw new ScopeChanged(); };
    }

    private enum Path { SUPPLIED, RECORDED, RECEIPT }

    public Receipt confirm(CourierAccess actor, UUID site, Authority proof, FailureInput input,
                           Optional<DeliveryReattempts.Request> predecessor) {
        return execute(actor, site, proof, input, Objects.requireNonNull(predecessor), Path.SUPPLIED);
    }

    public Receipt confirmReattempt(CourierAccess actor, UUID site, Authority proof, FailureInput input) {
        if (input.expectedHistory().version() != 3) throw new ScopeChanged();
        return execute(actor, site, proof, input, Optional.empty(), Path.RECORDED);
    }

    public Receipt recover(CourierAccess actor, UUID site, Authority proof, FailureInput original) {
        return execute(actor, site, proof, original, Optional.empty(), Path.RECEIPT);
    }

    private Receipt execute(CourierAccess actor, UUID site, Authority proof, FailureInput input,
                            Optional<DeliveryReattempts.Request> predecessor, Path path) {
        boolean recovery = path == Path.RECEIPT;
        Objects.requireNonNull(proof);
        var thread = Thread.currentThread();
        class Bound implements Authority {
            boolean live = true;
            boolean receiptAuthorized;
            Object holder;

            private void check(Object resource, Release effective) {
                if (!live || thread != Thread.currentThread() || resource == null
                        || (holder != null && holder != resource) || !input.release().equals(effective))
                    throw new ScopeChanged();
                holder = resource;
                actor.requireCurrent(resource);
                if (!effective.courierId().equals(actor.accountId())) throw new ScopeChanged();
                access.require(actor, resource, site, effective);
            }

            public void requireReceipt(Object resource, Release effective, UUID key) {
                // Orders can return the original receipt without ever requesting lineage.
                if (!input.originalKey().equals(key)) throw new ScopeChanged();
                check(resource, effective);
                proof.requireReceipt(resource, effective, key);
                receiptAuthorized = true;
            }

            public void requireCurrent(Object resource, Release effective) {
                if (recovery) throw new ScopeChanged();
                check(resource, effective);
                proof.requireCurrent(resource, effective);
            }

            public void requireLineage(Object resource, Release original, Release effective, Revision decision) {
                if (recovery) throw new ScopeChanged();
                check(resource, effective);
                var history = input.expectedHistory();
                if (decision == null) {
                    if (predecessor.isPresent() || history.version() != 1 || !effective.equals(original))
                        throw new ScopeChanged();
                } else if (path == Path.RECORDED) {
                    if (decision.version() != 3) throw new ScopeChanged();
                    recorded.requireRecordedSuccessor(actor, resource, site, original, effective, history, decision);
                } else {
                    var request = predecessor.orElseThrow(ScopeChanged::new);
                    if (!request.release().equals(original) || !request.history().id().equals(history.id())
                            || history.version() != 3 || decision.version() != 3) throw new ScopeChanged();
                    supplied.requireSuccessor(actor, resource, site, request, effective, decision);
                }
                proof.requireLineage(resource, original, effective, decision);
            }
        }
        var bound = new Bound();
        try {
            var receipt = recovery ? orders.recover(bound, input) : orders.confirm(bound, input);
            // An early return must still come from the authorized command and exact history.
            var expected = input.expectedHistory();
            if (!bound.receiptAuthorized || receipt == null || receipt.id() == null
                    || receipt.id().equals(new UUID(0, 0)) || receipt.recordedAt() == null
                    || receipt.attempt() == null || receipt.attempt().version() != 1
                    || receipt.history() == null || !expected.id().equals(receipt.history().id())
                    || receipt.history().version() != expected.version() + 1) throw new ScopeChanged();
            return receipt;
        } finally {
            bound.live = false;
        }
    }
}
