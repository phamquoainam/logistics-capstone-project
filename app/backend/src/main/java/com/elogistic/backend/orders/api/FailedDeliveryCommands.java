package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Objects;

/** Internal Orders contract. Only a trusted workflow can issue proofs. No HTTP or runtime activation. */
public interface FailedDeliveryCommands {
    interface NewRelease {
        /** Only the winning two-sided confirmation, exact set and newly committed movement in this transaction. */
        void requireCurrent(Object resource);
        UUID operationId();
        List<Release> items();
    }

    /** The issuer independently retains private checks for the operation, current Courier, holder,
     * non-COD cohort and active policy through commit. Public callbacks expire on return.
     * Any successor assignment must be independently verified against the approved predecessor. */
    interface Authority extends FailedDeliveryReads.Access {
        void requireLineage(Object resource, Release original, Release effective, Revision previousDecision);
        /** Current actor, original command scope and retained immutable binding for lost-response recovery. */
        void requireReceipt(Object resource, Release effective, UUID originalKey);
    }

    interface Dispatcher extends Authority {
        UUID actorId();
        void requireApproval(Object resource, Release release, Revision failedAttempt);
    }

    record FailureInput(UUID originalKey, Release release, Revision expectedHistory, long completionVersion,
                        Reason reason, ContactOutcome contact, SiteVerification site, boolean courierConfirmed) {
        public FailureInput {
            Objects.requireNonNull(originalKey);
            Objects.requireNonNull(release);
            Objects.requireNonNull(expectedHistory);
            Objects.requireNonNull(reason);
            VerifiedContact.verify(contact,site).requireReason(reason);
            if (!courierConfirmed || completionVersion != 1 || originalKey.equals(new UUID(0,0)))
                throw new IllegalArgumentException("INVALID_FAILURE_INPUT");
        }
        @Override public String toString() { return "FailureInput[redacted]"; }
    }
    record Receipt(UUID id, Revision attempt, Revision history, Instant recordedAt) {}
    record Expected(Release release, Revision attempt, Revision history) {
        public Expected {
            Objects.requireNonNull(release);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(history);
        }
    }

    void initialize(NewRelease release);
    Receipt confirm(Authority proof, FailureInput input);
    Receipt recover(Authority proof, FailureInput original);
    Revision approveReattempt(Dispatcher proof, UUID key, Expected expected);
    HandbackRequestReads.Designation request(HandbackDesignationEvidence proof, UUID key, List<Expected> items);
    /** Explicit TEST-only designation for the original failure after its approved successor expired.
     * The caller supplies the original release, first attempt and approved history v3. */
    default HandbackRequestReads.Designation requestExpired(HandbackDesignationEvidence proof,UUID key,Expected original) {
        throw new IllegalStateException("EXPIRED_SUCCESSOR_UNAVAILABLE");
    }
}
