package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.Objects;
import java.util.UUID;

/** Internal CUR-07 port. Neither the original Release nor a prior receipt authorizes a new assignment. */
public interface DeliveryReattempts {
    /** Server-resolved original load and first failed attempt. Never bind this record from HTTP. */
    record Request(Release release, UUID releaseOperationId, Revision attempt, Revision history) {
        public Request {
            Objects.requireNonNull(release);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(history);
            if (releaseOperationId == null || releaseOperationId.equals(new UUID(0, 0))
                    || attempt.version() != 1 || history.version() != 2)
                throw new DeliveryAssignments.Failure(DeliveryAssignments.Code.VALIDATION_FAILED);
        }
        @Override public String toString() { return "ReattemptRequest[redacted]"; }
    }

    /** Issued by the workflow for one Dispatcher. Retain private Identity, Orders,
     * non-COD, restrictions and holder checks until commit on the same resource.
     * Public callbacks are only usable inside their issuing scope. */
    interface Access extends DeliveryAssignments.OpsAccess {
        void requireReceipt(Object resource, UUID site, UUID key, Request original);
    }

    /** Admit the exact original assignment before consulting the first failure in Orders.
     * A successor changes the active parcel revision, never the original assignment receipt. */
    enum Lookup { CANDIDATE, RECORDED }
    interface Originals {
        DeliveryAssignments.Result withOriginal(DeliveryAssignments.OpsAccess actor, UUID station, UUID key,
                com.elogistic.backend.orders.api.StationParcelReads.Binding binding, Revision assignment,
                java.util.function.BiFunction<DeliveryAssignments.View, Lookup, DeliveryAssignments.Result> command);
    }

    interface Approval extends Access {
        /** Resolve and verify the request, then call Orders.approveReattempt once in this transaction. */
        Revision approve(Object resource, UUID site, UUID key, Request original);
    }

    DeliveryAssignments.Result submit(Approval proof, UUID site, UUID key, Request original);
    /** Read only. An unknown key never approves a decision or creates a new assignment. */
    DeliveryAssignments.Result recover(Access proof, UUID site, UUID key, Request original);

    /**
     * Dispatch part of Orders' requireLineage for the second attempt only. Run inside
     * the current Courier transaction after Orders has locked the original history.
     * Binds the persisted predecessor, decision and current holding through commit.
     * The workflow must separately retain failure permission, non-COD, terminal,
     * restrictions and POD checks. Never use this as authorization for a receipt.
     */
    void requireSuccessor(DeliveryAssignments.CourierAccess courier, Object resource, UUID site,
                          Request original, Release effective, Revision decision);

    /** Same checks after a new admission, without retaining the Dispatcher's command.
     * Orders supplies the original Release and approval under its locked history. */
    void requireRecordedSuccessor(DeliveryAssignments.CourierAccess courier, Object resource, UUID site,
                                  Release original, Release effective, Revision history, Revision decision);
}
