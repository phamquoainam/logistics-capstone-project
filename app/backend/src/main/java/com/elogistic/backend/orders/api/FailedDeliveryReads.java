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

    enum Reason { UNREACHABLE, RECIPIENT_ABSENT, RECIPIENT_RESCHEDULED, REFUSED, WRONG_ADDRESS, SITE_INACCESSIBLE,
        INCOMPLETE_ADDRESS, DAMAGED, OTHER, COD_PAYMENT_REFUSED, COD_PAYMENT_UNAVAILABLE }
    enum ContactOutcome {
        NO_ANSWER, CONNECTION_FAILED, REACHED_WITHOUT_CONFIRMATION,
        RECIPIENT_CONFIRMED_ABSENCE, RECIPIENT_REQUESTED_RESCHEDULE, RECIPIENT_REFUSED,
        RECIPIENT_REFUSED_COD, RECIPIENT_UNABLE_TO_PAY_COD
    }
    enum SiteVerification {
        NOT_VERIFIED, CLOSED_DOOR_ONLY, ADDRESS_UNCLEAR, WRONG_ADDRESS, INACCESSIBLE, DAMAGED, OTHER,
        /** Courier reached the correct destination, tried contact and verified nobody eligible was present. */
        VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT
    }
    enum AbsenceSource { RECIPIENT, COURIER_ON_SITE }

    /**
     * Orders retains the original observations. Consumers see only the verified classification.
     * Never accept an assertion of verification from a client.
     */
    final class VerifiedContact {
        private final ContactOutcome outcome;
        private final SiteVerification site;
        private final Reason reason;

        private VerifiedContact(ContactOutcome outcome, SiteVerification site, Reason reason) {
            this.outcome = outcome;
            this.site = site;
            this.reason = reason;
        }

        public static VerifiedContact verify(ContactOutcome outcome, SiteVerification site) {
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(site);
            Reason confirmed = switch (outcome) {
                case RECIPIENT_CONFIRMED_ABSENCE -> Reason.RECIPIENT_ABSENT;
                case RECIPIENT_REQUESTED_RESCHEDULE -> Reason.RECIPIENT_RESCHEDULED;
                case RECIPIENT_REFUSED -> Reason.REFUSED;
                case RECIPIENT_REFUSED_COD -> Reason.COD_PAYMENT_REFUSED;
                case RECIPIENT_UNABLE_TO_PAY_COD -> Reason.COD_PAYMENT_UNAVAILABLE;
                default -> null;
            };
            if (confirmed != null) {
                if (site == SiteVerification.WRONG_ADDRESS || site == SiteVerification.INACCESSIBLE
                        || site == SiteVerification.ADDRESS_UNCLEAR || site == SiteVerification.DAMAGED
                        || site == SiteVerification.OTHER)
                    throw new IllegalArgumentException("CONFLICTING_SITE_EVIDENCE");
                return new VerifiedContact(outcome, site, confirmed);
            }
            Reason reason = switch (site) {
                case VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT -> Reason.RECIPIENT_ABSENT;
                case WRONG_ADDRESS -> Reason.WRONG_ADDRESS;
                case INACCESSIBLE -> Reason.SITE_INACCESSIBLE;
                case CLOSED_DOOR_ONLY, NOT_VERIFIED -> {
                    if (outcome != ContactOutcome.NO_ANSWER && outcome != ContactOutcome.CONNECTION_FAILED)
                        throw new IllegalArgumentException("CONTACT_EVIDENCE_INSUFFICIENT");
                    yield Reason.UNREACHABLE;
                }
                case ADDRESS_UNCLEAR -> Reason.INCOMPLETE_ADDRESS;
                case DAMAGED -> Reason.DAMAGED;
                case OTHER -> Reason.OTHER;
            };
            return new VerifiedContact(outcome, site, reason);
        }

        /** Validate the declared category without changing the retained observation. */
        void requireReason(Reason actual) {
            if (actual==null || reason!=actual) throw new IllegalArgumentException("UNVERIFIED_ATTEMPT");
        }

        public Optional<AbsenceSource> absenceSource() {
            if (reason != Reason.RECIPIENT_ABSENT || outcome == null) return Optional.empty();
            return Optional.of(outcome == ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE
                    ? AbsenceSource.RECIPIENT : AbsenceSource.COURIER_ON_SITE);
        }

        @Override public boolean equals(Object other) {
            return other instanceof VerifiedContact that && outcome == that.outcome && site == that.site && reason == that.reason;
        }
        @Override public int hashCode() { return Objects.hash(outcome, site, reason); }
        @Override public String toString() { return "VerifiedContact[redacted]"; }
    }

    /** Confirmation and server time belong to exactly this revision of the failure and its release. */
    record AttemptEvidence(Failed failure, Reason reason, VerifiedContact contact,
                           boolean courierConfirmed, Instant failedAt) {
        public AttemptEvidence {
            Objects.requireNonNull(failure);
            Objects.requireNonNull(reason);
            Objects.requireNonNull(failedAt);
            if (!courierConfirmed || contact == null || contact.reason != reason)
                throw new IllegalArgumentException("UNVERIFIED_ATTEMPT");
            boolean historical = failure.source().policy().equals(HISTORICAL_POLICY);
            if (historical != (contact.outcome == null) || historical && !java.util.Set.of(Reason.RECIPIENT_ABSENT,
                    Reason.REFUSED, Reason.RECIPIENT_RESCHEDULED, Reason.UNREACHABLE, Reason.WRONG_ADDRESS).contains(reason))
                throw new IllegalArgumentException("INCOMPATIBLE_CONTACT_EVIDENCE");
        }

        private static final DeliveryRestrictionReads.Policy HISTORICAL_POLICY =
                new DeliveryRestrictionReads.Policy("DEC-16", "2026-12-13");

        /** Historical DEC-16 projections do not assert a new source or rewrite their evidence. */
        public AttemptEvidence(Failed failure, Reason reason, boolean verifiedContact,
                               boolean courierConfirmed, Instant failedAt) {
            this(failure, reason, verifiedContact ? new VerifiedContact(null, null, reason) : null,
                    courierConfirmed, failedAt);
        }

        public boolean verifiedContact() { return contact != null; }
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
