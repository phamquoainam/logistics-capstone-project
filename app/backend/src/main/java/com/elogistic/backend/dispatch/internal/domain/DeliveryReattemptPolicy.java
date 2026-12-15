package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * CUR-07 review only. Callers must establish Dispatcher admission and read these
 * facts under live authority. Snapshots never issue an assignment or a transfer.
 */
public final class DeliveryReattemptPolicy {
    // Proposed binding for the 15 December decision, never a default for earlier histories.
    static final DeliveryRestrictionReads.Policy POLICY = new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-15");
    private static final Duration WINDOW = Duration.ofHours(24);

    public enum Reason { RECIPIENT_ABSENT, RECIPIENT_RESCHEDULED, RECIPIENT_REFUSED }
    public enum Decision { REATTEMPT_REVIEW, HAND_BACK_REQUEST_ONLY, BLOCKED }

    /** Internal evidence from Orders, not client input or an HTTP reason catalogue. */
    public record Evidence(FailedDeliveryReads.Failed failure, Reason reason, boolean verifiedContact,
                           boolean courierConfirmed, Instant failedAt) {}

    public record Review(String environment, UUID dispatcherSiteId, Instant serverNow, boolean verifiedNonCod,
                         ReleasedDeliveryAssignments.Snapshot possession, CurrentDeliveryFacts.ParcelFact current,
                         DeliveryRestrictionReads.Result restrictions) {}

    private DeliveryReattemptPolicy() {}

    public static Decision evaluate(Review review, FailedDeliveryReads.Result result,
                                    Evidence evidence, UUID proposedCourierId) {
        if (review == null || !review.verifiedNonCod()
                || !("LOCAL".equals(review.environment()) || "TEST".equals(review.environment()))
                || !(result instanceof FailedDeliveryReads.Failed failed)
                || !POLICY.equals(failed.source().policy()) || failed.source().maxAttempts() != 2
                || !(failed.disposition() instanceof FailedDeliveryReads.NoDecision)
                || evidence == null || !failed.equals(evidence.failure()) || evidence.reason() == null
                || !evidence.courierConfirmed() || !evidence.verifiedContact() || evidence.failedAt() == null
                || review.serverNow() == null || review.serverNow().isBefore(evidence.failedAt())
                || !matchesCurrentRelease(review, failed.release(), evidence.failedAt())
                || !(review.restrictions() instanceof DeliveryRestrictionReads.Available available)
                || !available.snapshot().binding().equals(failed.release().binding())) {
            return Decision.BLOCKED;
        }

        if (failed.confirmedAttempts() == failed.source().maxAttempts()
                || Duration.between(evidence.failedAt(), review.serverNow()).compareTo(WINDOW) >= 0) {
            return Decision.HAND_BACK_REQUEST_ONLY;
        }
        var restrictions = available.snapshot();
        return switch (evidence.reason()) {
            case RECIPIENT_REFUSED -> Decision.HAND_BACK_REQUEST_ONLY;
            case RECIPIENT_ABSENT, RECIPIENT_RESCHEDULED ->
                    failed.release().courierId().equals(proposedCourierId)
                    && clear(restrictions.restriction()) && clear(restrictions.hold())
                    && clear(restrictions.cancellation()) && clear(restrictions.returnDisposition())
                    ? Decision.REATTEMPT_REVIEW : Decision.BLOCKED;
        };
    }

    private static boolean clear(DeliveryRestrictionReads.Check check) {
        return check.disposition() == DeliveryRestrictionReads.Disposition.CLEAR;
    }

    private static boolean matchesCurrentRelease(Review review, FailedDeliveryReads.Release release, Instant failedAt) {
        var held = review.possession();
        var fact = review.current();
        if (held == null || fact == null || !fact.binding().equals(release.binding())
                || !(fact.terminalDelivery() instanceof CurrentDeliveryFacts.None<?>)
                || !(fact.assignment() instanceof CurrentDeliveryFacts.Present<?> active)) {
            return false;
        }
        var assignment = release.assignment();
        return held.siteId().equals(review.dispatcherSiteId())
                && new CurrentDeliveryFacts.ActiveAssignment(assignment.id(), release.courierId(),
                        held.siteId(), assignment.version()).equals(active.value())
                && held.reference().assignmentId().equals(assignment.id())
                && held.reference().assignmentVersion() == assignment.version()
                && held.courierId().equals(release.courierId())
                && held.movementId().equals(release.movementId())
                && !failedAt.isBefore(held.releasedAt())
                && held.items().stream().anyMatch(item -> item.binding().equals(release.binding())
                        && item.custodyVersion() == release.custodyVersion());
    }
}
