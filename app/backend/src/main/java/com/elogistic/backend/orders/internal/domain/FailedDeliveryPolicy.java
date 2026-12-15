package com.elogistic.backend.orders.internal.domain;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Failed;
import com.elogistic.backend.orders.api.FailedDeliveryReads.NoDecision;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Result;

/** Internal review categories, not a client reason or contact code list. */
public final class FailedDeliveryPolicy {
    private FailedDeliveryPolicy() {}

    private static final DeliveryRestrictionReads.Policy DEC16 =
            new DeliveryRestrictionReads.Policy("DEC-16", "2026-12-13");
    private static final int DEC16_MAX_ATTEMPTS = 3;

    public enum Review { REATTEMPT_REVIEW, RETURN_REVIEW, ADDRESS_VERIFICATION, BLOCKED }

    /** Only the 13 December policy can be interpreted here. This cannot approve any action. */
    public static Review review(Result result, AttemptEvidence current, DeliveryRestrictionReads.Result restrictions) {
        if (!(result instanceof Failed failed) || !(failed.disposition() instanceof NoDecision)
                || !DEC16.equals(failed.source().policy()) || failed.source().maxAttempts() != DEC16_MAX_ATTEMPTS
                || current == null || !failed.equals(current.failure())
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
