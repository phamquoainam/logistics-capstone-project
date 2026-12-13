package com.elogistic.backend.orders.internal.domain;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads.Check;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads.Policy;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicy.*;
import static com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicy.Review.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class FailedDeliveryPolicyTests {
    private final Binding parcel = new Binding(randomUUID(), randomUUID());
    private final Release release = new Release(parcel, revision(), randomUUID(), randomUUID(), 2);
    private final Revision attempt = revision();
    private final Source source = new Source(revision(), new Policy("DEC-16", "2026-12-13"), 3);
    private final Check clear = new Check(DeliveryRestrictionReads.Disposition.CLEAR, DeliveryRestrictionReads.Reason.NONE);
    private final DeliveryRestrictionReads.Result restrictions = facts(parcel, clear);

    private static Revision revision() { return new Revision(randomUUID(), 1); }

    private DeliveryRestrictionReads.Result facts(Binding binding, Check hold) {
        return new DeliveryRestrictionReads.Available(new DeliveryRestrictionReads.Snapshot(
                binding, randomUUID(), 1, new Policy("restriction", "1"), clear, hold, clear, clear));
    }

    private Failed failure(int count) { return new Failed(release, source, count, attempt, new NoDecision()); }

    private Evidence verified(int count, Reason reason) { return new Evidence(release, source, attempt, count, reason); }

    @Test void firstTwoFailuresPermitReviewOnlyAndThirdPrecludesAnotherAttempt() {
        for (Reason reason : new Reason[]{Reason.UNREACHABLE, Reason.RECIPIENT_ABSENT}) {
            assertEquals(REATTEMPT_REVIEW, review(failure(1), verified(1, reason), restrictions));
            assertEquals(REATTEMPT_REVIEW, review(failure(2), verified(2, reason), restrictions));
            assertEquals(RETURN_REVIEW, review(failure(3), verified(3, reason), restrictions));
        }
        assertThrows(IllegalArgumentException.class, () -> failure(4));
        assertThrows(IllegalArgumentException.class, () -> failure(0));
        var fourth = new Decision(revision(), attempt, Kind.REATTEMPT_APPROVED);
        assertThrows(IllegalArgumentException.class, () -> new Failed(release, source, 3, attempt, fourth));
    }

    @Test void policyLimitIsNotAProductConstant() {
        var other = new Source(revision(), new Policy("test-only", "2"), 1);
        var failure = new Failed(release, other, 1, attempt, new NoDecision());
        assertEquals(RETURN_REVIEW, review(failure, new Evidence(release, other, attempt, 1, Reason.UNREACHABLE), restrictions));
        assertEquals(BLOCKED, review(failure, verified(1, Reason.UNREACHABLE), restrictions));
        assertThrows(IllegalArgumentException.class, () -> new Source(revision(), source.policy(), 0));
    }

    @Test void refusalNeverNeedsThreeFailuresAndAnAddressRequiresVerification() {
        assertEquals(RETURN_REVIEW, review(failure(1), verified(1, Reason.REFUSED), restrictions));
        assertEquals(ADDRESS_VERIFICATION, review(failure(1), verified(1, Reason.WRONG_ADDRESS), restrictions));
        assertEquals(ADDRESS_VERIFICATION, review(failure(3), verified(3, Reason.WRONG_ADDRESS), restrictions));
        assertEquals(BLOCKED, review(failure(1), verified(1, null), restrictions));
    }

    @Test void anOpenReleaseCanHavePreviousAttemptsButNeverProvesFailure() {
        var next = new Release(parcel, revision(), randomUUID(), randomUUID(), 4);
        var open = new NoFailure(next, source, 2);
        assertEquals(2, open.confirmedAttempts());
        assertEquals(BLOCKED, review(open, verified(1, Reason.UNREACHABLE), restrictions));
        assertThrows(IllegalArgumentException.class, () -> new NoFailure(next, source, 3));
        assertEquals(BLOCKED, review(failure(2), new Evidence(next, source, attempt, 2, Reason.UNREACHABLE), restrictions));
    }

    @Test void missingSourceOrDecisionIsNeverASubstituteForVerifiedAbsence() {
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) {
            assertEquals(BLOCKED, review(new Unavailable(reason), verified(1, Reason.UNREACHABLE), restrictions));
            assertEquals(BLOCKED, review(failure(1), verified(1, Reason.UNREACHABLE), new DeliveryRestrictionReads.Unavailable(reason)));
        }
        assertEquals(BLOCKED, review(null, verified(1, Reason.UNREACHABLE), restrictions));
        assertEquals(BLOCKED, review(failure(1), null, restrictions));
        assertEquals(BLOCKED, review(failure(1), verified(1, Reason.UNREACHABLE), null));
        assertThrows(NullPointerException.class, () -> new Failed(release, source, 1, attempt, null));
    }

    @Test void neverReadSiblingRestrictionsOrAcceptAnotherShipmentOrHold() {
        for (var other : new Binding[]{new Binding(randomUUID(), parcel.shipmentId()), new Binding(parcel.parcelId(), randomUUID())})
            assertEquals(BLOCKED, review(failure(1), verified(1, Reason.RECIPIENT_ABSENT), facts(other, clear)));
        var hold = new Check(DeliveryRestrictionReads.Disposition.BLOCKING, DeliveryRestrictionReads.Reason.ACTIVE_HOLD);
        assertEquals(BLOCKED, review(failure(2), verified(2, Reason.RECIPIENT_ABSENT), facts(parcel, hold)));
    }

    @Test void staleRevisionOrExistingDispositionCannotOpenAnotherReview() {
        var stale = new Revision(attempt.id(), 2);
        assertEquals(BLOCKED, review(failure(1), new Evidence(release, source, stale, 1, Reason.RECIPIENT_ABSENT), restrictions));
        var wrong = new Decision(revision(), stale, Kind.RETURN_REVIEW);
        assertThrows(IllegalArgumentException.class, () -> new Failed(release, source, 1, attempt, wrong));
        var original = new Decision(revision(), attempt, Kind.RETURN_REVIEW);
        var decided = new Failed(release, source, 1, attempt, original);
        assertEquals(BLOCKED, review(decided, verified(1, Reason.UNREACHABLE), restrictions));
    }

    @Test void inconsistentCountOrPolicyHistoryIsBlockedEvenForReturnReview() {
        assertEquals(BLOCKED, review(failure(1), verified(3, Reason.REFUSED), restrictions));
        var changed = new Source(new Revision(source.history().id(), 2), source.policy(), 3);
        var current = new Evidence(release, changed, attempt, 1, Reason.UNREACHABLE);
        assertEquals(BLOCKED, review(failure(1), current, restrictions));
        assertEquals(BLOCKED, review(failure(1), verified(1, Reason.REFUSED), null));
        var sibling = facts(new Binding(randomUUID(), parcel.shipmentId()), clear);
        assertEquals(BLOCKED, review(failure(3), verified(3, Reason.UNREACHABLE), sibling));
    }

    @Test void reviewUsesTheLifetimeCountAcrossDifferentAssignmentsAndReleaseMovements() {
        for (int count = 1; count <= 3; count++) {
            var leg = new Release(parcel, revision(), randomUUID(), randomUUID(), 2L * count);
            var history = new Source(new Revision(source.history().id(), count), source.policy(), 3);
            var failed = new Failed(leg, history, count, revision(), new NoDecision());
            var current = new Evidence(leg, history, failed.attempt(), count, Reason.RECIPIENT_ABSENT);
            var expected = count < 3 ? REATTEMPT_REVIEW : RETURN_REVIEW;
            assertEquals(expected, review(failed, current, restrictions));
            assertEquals(expected, review(failed, current, restrictions));
            assertEquals(count, failed.confirmedAttempts());
        }
    }

    @Test void exactPositiveReferencesAndReleasedCustodyAreRequired() {
        var zero = new UUID(0, 0);
        assertThrows(IllegalArgumentException.class, () -> new Revision(zero, 1));
        assertThrows(IllegalArgumentException.class, () -> new Revision(randomUUID(), 0));
        assertThrows(IllegalArgumentException.class, () -> new Release(parcel, revision(), zero, randomUUID(), 2));
        assertThrows(IllegalArgumentException.class, () -> new Release(parcel, revision(), randomUUID(), randomUUID(), 1));
    }
}
