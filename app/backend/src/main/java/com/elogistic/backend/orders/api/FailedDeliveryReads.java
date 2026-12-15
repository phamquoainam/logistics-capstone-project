package com.elogistic.backend.orders.api;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Orders read contract for a single member of an issued handback or disposition set.
 * No runtime issuer or provider is installed here. A copied result never grants
 * permission to receive, reassign, release or return a parcel.
 */
public interface FailedDeliveryReads {
    record Revision(UUID id, long version) {
        public Revision {
            requireId(id);
            if (version < 1) throw new IllegalArgumentException("POSITIVE_REVISION_REQUIRED");
        }
    }

    /** Custody version immediately after release. It is not a claim about the current holder. */
    record Release(StationParcelReads.Binding binding, Revision assignment, UUID courierId,
                   UUID movementId, long custodyVersion) {
        public Release {
            requireId(binding.parcelId());
            requireId(binding.shipmentId());
            Objects.requireNonNull(assignment);
            requireId(courierId);
            requireId(movementId);
            if (custodyVersion < 2) throw new IllegalArgumentException("RELEASED_CUSTODY_REQUIRED");
        }
    }

    record Source(Revision history, DeliveryRestrictionReads.Policy policy, int maxAttempts) {
        public Source {
            Objects.requireNonNull(history);
            Objects.requireNonNull(policy);
            if (maxAttempts < 1) throw new IllegalArgumentException("ATTEMPT_LIMIT_REQUIRED");
        }
    }

    /** Orders decision, distinct from the physical receipt and any return authorization. */
    sealed interface Disposition permits NoDecision, Decision {}
    record NoDecision() implements Disposition {}
    enum Kind { REATTEMPT_APPROVED, RETURN_REVIEW, ADDRESS_VERIFICATION }
    record Decision(Revision reference, Revision attempt, Kind kind) implements Disposition {
        public Decision {
            Objects.requireNonNull(reference);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(kind);
        }
    }

    sealed interface Result permits Unavailable, NoFailure, Failed {}
    /** Includes unverified absence, stale history, unsupported policy or an incompatible terminal fact. */
    record Unavailable(DeliveryRestrictionReads.UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }
    /** Verified absence for this release only. Earlier confirmed attempts can still exist. */
    record NoFailure(Release release, Source source, int confirmedAttempts) implements Result {
        public NoFailure {
            Objects.requireNonNull(release);
            if (confirmedAttempts < 0 || confirmedAttempts >= source.maxAttempts())
                throw new IllegalArgumentException("INVALID_OPEN_ATTEMPT_COUNT");
        }
    }
    /** Count covers the lifetime of this Parcel, including the indicated confirmed failure. */
    record Failed(Release release, Source source, int confirmedAttempts, Revision attempt,
                  Disposition disposition) implements Result {
        public Failed {
            Objects.requireNonNull(release);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(disposition);
            if (confirmedAttempts < 1 || confirmedAttempts > source.maxAttempts())
                throw new IllegalArgumentException("INVALID_FAILED_ATTEMPT_COUNT");
            if (disposition instanceof Decision decision) {
                if (!attempt.equals(decision.attempt()))
                    throw new IllegalArgumentException("STALE_ATTEMPT_DECISION");
                if (decision.kind() == Kind.REATTEMPT_APPROVED && confirmedAttempts >= source.maxAttempts())
                    throw new IllegalArgumentException("ATTEMPT_LIMIT_REACHED");
            }
        }
    }

    /** Internal categories only. A contact outcome is verified by Orders, never supplied as a flag by a client. */
    enum Reason { UNREACHABLE, RECIPIENT_ABSENT, RECIPIENT_RESCHEDULED, REFUSED, WRONG_ADDRESS }

    /** Confirmation and server time belong to exactly this revision of the failure and its release. */
    record AttemptEvidence(Failed failure, Reason reason, boolean verifiedContact,
                           boolean courierConfirmed, Instant failedAt) {
        public AttemptEvidence {
            Objects.requireNonNull(failure);
            Objects.requireNonNull(reason);
            Objects.requireNonNull(failedAt);
            if (!verifiedContact || !courierConfirmed)
                throw new IllegalArgumentException("UNVERIFIED_ATTEMPT");
        }

        @Override public String toString() { return "AttemptEvidence[redacted]"; }
    }

    /** Issued only inside the owning Workflow. Check exact resource, site, set, operation,
     * caller and current custody there. A receiving Station does not hold the Parcel yet. */
    interface Access {
        void requireCurrent(Object physicalResource, Release release);
    }
    interface View {
        Result result();
        /** Present exactly for Failed. Missing or inconsistent evidence requires Unavailable, never NoFailure. */
        Optional<AttemptEvidence> evidence();
        void requireCurrent(Object physicalResource);
    }
    /**
     * Revalidate binding, evidence, policy, history, terminal state and disposition in the
     * same transaction, connection and thread through commit. The public view expires on
     * callback exit. Private commit checks must not depend on an escaped callback.
     */
    <T> T read(Access access, Release release, Function<View, T> projection);

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("ID_REQUIRED");
    }
}
