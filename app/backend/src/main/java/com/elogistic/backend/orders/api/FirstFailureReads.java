package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryCommands.Expected;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/** Backend-only input to the Dispatch command. Never serialize to a client or use as authority. */
public interface FirstFailureReads {
    record Original(Expected expected, UUID releaseOperationId) {
        public Original {
            Objects.requireNonNull(expected);
            if (expected.attempt().version()!=1 || expected.history().version()!=2
                    || releaseOperationId==null || releaseOperationId.equals(new UUID(0,0)))
                throw new IllegalArgumentException("FIRST_FAILURE_REQUIRED");
        }
        @Override public String toString() { return "FirstFailure[redacted]"; }
    }

    /** Workflow checks the issued Dispatcher, exact Station and original assignment before lookup.
     * Retain private checks on the same transaction through commit, including current grants,
     * non-COD and the correct current or historical binding. Never infer a site from a release. */
    interface Access {
        UUID actorId();
        void requireOriginal(Object resource, UUID station, Binding binding, Revision assignment,
                             UUID key, boolean recovery);
    }

    /** Invoke Dispatch submit here. The callback must obtain the matching V93 approval through
     * approveReattempt and persist the linked assignment atomically, or throw and roll back. */
    <T> T withCandidate(Access access, UUID station, Binding binding, Revision assignment,
                        UUID key, Function<Original,T> submit);

    /** Invoke only Dispatch recover. Exact recorded actor/key and immutable first approval required.
     * No new decision, no current eligibility assertion, even if the parcel has since moved. */
    <T> T withRecorded(Access access, UUID station, Binding binding, Revision assignment,
                       UUID key, Function<Original,T> recover);
}
