package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * CUR-07 review only. Callers must establish Dispatcher admission and read these
 * facts under live authority. Snapshots never issue an assignment or a transfer.
 */
public final class DeliveryReattemptPolicy {
    public enum Decision { REATTEMPT_REVIEW, HAND_BACK_REQUEST_ONLY, BLOCKED }

    public record Review(String environment, UUID dispatcherSiteId, Instant serverNow, boolean verifiedNonCod,
                         ReleasedDeliveryAssignments.Snapshot possession, CurrentDeliveryFacts.ParcelFact current,
                         DeliveryRestrictionReads.Result restrictions) {}

    private DeliveryReattemptPolicy() {}

    /** Call inside the Orders callback. Never retain the issued view or trust client snapshots. */
    public static Decision reviewCurrent(Review review, FailedDeliveryReads.View view,
                                         Object physicalResource, UUID proposedCourierId) {
        Objects.requireNonNull(physicalResource);
        Objects.requireNonNull(view).requireCurrent(physicalResource);
        var result = view.result();
        var evidence = view.evidence();
        var decision = evaluate(review, result, evidence.orElse(null), proposedCourierId);
        view.requireCurrent(physicalResource);
        return decision;
    }

    static Decision evaluate(Review review, FailedDeliveryReads.Result result,
                             AttemptEvidence evidence, UUID proposedCourierId) {
        if (review == null || !review.verifiedNonCod()
                || !("LOCAL".equals(review.environment()) || "TEST".equals(review.environment()))
                || !(result instanceof FailedDeliveryReads.Failed failed)
                || !DeliveryReattemptLink.POLICY.equals(failed.source().policy())
                || failed.source().maxAttempts() != DeliveryReattemptLink.MAX_ATTEMPTS
                || !(failed.disposition() instanceof FailedDeliveryReads.NoDecision)
                || evidence == null || !failed.equals(evidence.failure())
                || review.serverNow() == null || review.serverNow().isBefore(evidence.failedAt())
                || !matchesCurrentRelease(review, failed.release(), evidence.failedAt())
                || !(review.restrictions() instanceof DeliveryRestrictionReads.Available available)
                || !available.snapshot().binding().equals(failed.release().binding())) {
            return Decision.BLOCKED;
        }

        if (failed.confirmedAttempts() == failed.source().maxAttempts()
                || Duration.between(evidence.failedAt(), review.serverNow()).compareTo(DeliveryReattemptLink.WINDOW) >= 0) {
            return Decision.HAND_BACK_REQUEST_ONLY;
        }
        var restrictions = available.snapshot();
        return switch (evidence.reason()) {
            case REFUSED -> Decision.HAND_BACK_REQUEST_ONLY;
            case WRONG_ADDRESS, UNREACHABLE, SITE_INACCESSIBLE, INCOMPLETE_ADDRESS, DAMAGED, OTHER,
                    COD_PAYMENT_UNAVAILABLE, COD_PAYMENT_REFUSED -> Decision.BLOCKED;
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
