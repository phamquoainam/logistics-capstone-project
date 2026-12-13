package com.elogistic.backend.orders.internal.domain;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Failed;
import com.elogistic.backend.orders.api.FailedDeliveryReads.NoDecision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Result;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Source;

/** Internal review categories, not a client reason or contact code list. */
public final class FailedDeliveryPolicy {
    private FailedDeliveryPolicy() {}

    public enum Reason { UNREACHABLE, RECIPIENT_ABSENT, REFUSED, WRONG_ADDRESS }
    public enum Review { REATTEMPT_REVIEW, RETURN_REVIEW, ADDRESS_VERIFICATION, BLOCKED }

    /** From the current, verified evidence only. Never decoded from the command. */
    public record Evidence(Release release, Source source, Revision attempt, int confirmedAttempts, Reason reason) {}

    /** Select a review path for an undecided failure. This cannot approve any action. */
    public static Review review(Result result, Evidence current, DeliveryRestrictionReads.Result restrictions) {
        if (!(result instanceof Failed failed) || !(failed.disposition() instanceof NoDecision)
                || current == null || current.reason() == null
                || !failed.release().equals(current.release()) || !failed.source().equals(current.source())
                || !failed.attempt().equals(current.attempt())
                || failed.confirmedAttempts() != current.confirmedAttempts()
                || !(restrictions instanceof DeliveryRestrictionReads.Available available)
                || !failed.release().binding().equals(available.snapshot().binding())) return Review.BLOCKED;
        return switch (current.reason()) {
            case WRONG_ADDRESS -> Review.ADDRESS_VERIFICATION;
            case REFUSED -> Review.RETURN_REVIEW;
            case UNREACHABLE, RECIPIENT_ABSENT -> {
                if (failed.confirmedAttempts() >= failed.source().maxAttempts()) yield Review.RETURN_REVIEW;
                var facts = available.snapshot();
                yield clear(facts.restriction()) && clear(facts.hold()) && clear(facts.cancellation())
                        && clear(facts.returnDisposition()) ? Review.REATTEMPT_REVIEW : Review.BLOCKED;
            }
        };
    }

    private static boolean clear(DeliveryRestrictionReads.Check check) {
        return check.disposition() == DeliveryRestrictionReads.Disposition.CLEAR;
    }
}
