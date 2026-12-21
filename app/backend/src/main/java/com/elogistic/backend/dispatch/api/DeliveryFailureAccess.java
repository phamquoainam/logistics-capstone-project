package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** BC-074 Dispatch gate for live failure commands and exact-key receipts.
 * Invoke from the native Courier workflow in the owning transaction on every
 * attempt, including replay. Never substitute DELIVERY_CONFIRM or a prior result.
 * Orders still owns the operation, original key, attempt and terminal facts.
 * The issuer must verify non-COD, restrictions, release lineage and POD separately.
 */
@FunctionalInterface
public interface DeliveryFailureAccess {
    void require(DeliveryAssignments.CourierAccess actor, Object resource, UUID site, Release effective);

    /** Internal command input only. No client-provided holder, movement or ledger history.
     * Empty approval denotes a verified original assignment. Missing custody or an
     * unavailable link source always fails before the callback. */
    record Selection(Release effective, Optional<Revision> approval) {
        public Selection {
            Objects.requireNonNull(effective);
            if (Objects.requireNonNull(approval).isPresent() && approval.get().version() != 3)
                throw new IllegalArgumentException("REATTEMPT_REVISION_REQUIRED");
        }
        @Override public String toString() { return "FailureSelection[redacted]"; }
    }

    /** Server-resolved V94 lineage only. No Dispatcher submission, approval or recovery. */
    @FunctionalInterface
    interface Recorded {
        void requireRecordedSuccessor(DeliveryAssignments.CourierAccess courier, Object resource, UUID site,
                                      Release original, Release effective, Revision history, Revision decision);
    }

    record Reporting(Selections selections, DeliveryFailureAccess access, Recorded recorded) {
        public Reporting {
            Objects.requireNonNull(selections);
            Objects.requireNonNull(access);
            Objects.requireNonNull(recorded);
        }
    }

    interface Selections {
        <T> T withCurrent(DeliveryAssignments.CourierAccess actor, UUID site, Binding parcel, Revision assignment,
                          Function<Selection, T> work);
    }
}
