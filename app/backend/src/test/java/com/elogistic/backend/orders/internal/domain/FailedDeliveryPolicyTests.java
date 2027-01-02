package com.elogistic.backend.orders.internal.domain;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads.Check;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads.Policy;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import com.elogistic.backend.orders.api.HandbackRequestReads;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import com.elogistic.backend.orders.api.HandbackRequestReads.Item;
import com.elogistic.backend.orders.api.HandbackDesignationEvidence;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicy.*;
import static com.elogistic.backend.orders.internal.domain.FailedDeliveryPolicy.Review.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class FailedDeliveryPolicyTests {
    @Test void expiredSuccessorRetainsOneFailureAndDistinctHistoryWithoutChangingHolder() {
        var root=randomUUID();
        var original=new Item(release,attempt,new Revision(root,2));
        var approved=new Revision(randomUUID(),3);
        var history=new Revision(root,3);
        var replacement=new Release(parcel,revision(),release.courierId(),release.movementId(),release.custodyVersion());
        var item=new Item(replacement,attempt,history);
        var proof=new HandbackRequestReads.ExpiredSuccessor(original,approved,item);
        var decision=new Decision(approved,attempt,Kind.REATTEMPT_APPROVED);
        var first=new Failed(release,new Source(history,new Policy("CUR-07","2026-12-15"),2),1,attempt,decision);
        var facts=Map.of(parcel,evidence(first,Reason.RECIPIENT_ABSENT));
        var designated=new Designation(revision(),revision(),parcel.shipmentId(),release.courierId(),List.of(item));
        var current=new HandbackRequestReads.Current(designated,facts,java.util.Optional.of(proof));
        assertEquals(proof,current.expired().orElseThrow());
        assertEquals(1,current.evidence().get(parcel).failure().confirmedAttempts());
        assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.Current(designated,facts));
        var wrong=new HandbackRequestReads.ExpiredSuccessor(original,new Revision(randomUUID(),3),item);
        assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.Current(designated,facts,java.util.Optional.of(wrong)));
        for(var bad:List.of(release,new Release(parcel,revision(),randomUUID(),release.movementId(),2),
                new Release(parcel,revision(),release.courierId(),randomUUID(),2),
                new Release(parcel,revision(),release.courierId(),release.movementId(),3),
                new Release(parcel,new Revision(randomUUID(),2),release.courierId(),release.movementId(),2)))
            assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.ExpiredSuccessor(
                    original,approved,new Item(bad,attempt,history)));
        for(var bad:List.of(new Item(replacement,revision(),history),
                new Item(replacement,attempt,new Revision(root,4)),new Item(replacement,attempt,new Revision(randomUUID(),3))))
            assertThrows(IllegalArgumentException.class,()->new HandbackRequestReads.ExpiredSuccessor(original,approved,bad));
    }
    @Test void successorWriteUsesFirstFailureEvenAfterEarlyApproval() {
        var first=Instant.parse("2026-12-20T15:00:00.123456Z");
        var approved=first.plusSeconds(120);
        var cutoff=first.plusSeconds(86400);
        assertTrue(successorWriteAllowed(first,approved,approved));
        assertTrue(successorWriteAllowed(first,approved,cutoff.minusNanos(1000)));
        assertFalse(successorWriteAllowed(first,approved,cutoff));
        assertFalse(successorWriteAllowed(first,approved,cutoff.plusNanos(1000)));
        assertFalse(successorWriteAllowed(first,cutoff.minusNanos(1000),cutoff));
        assertFalse(successorWriteAllowed(first,first.minusNanos(1000),approved));
        assertFalse(successorWriteAllowed(first,approved,approved.minusNanos(1000)));
        assertFalse(successorWriteAllowed(null,approved,cutoff));
        assertFalse(successorWriteAllowed(first,null,cutoff));
        assertFalse(successorWriteAllowed(first,approved,null));
    }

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

    private final Instant failedAt = Instant.parse("2026-12-13T03:10:00Z");

    private AttemptEvidence evidence(Failed failed, Reason reason) {
        if (failed.source().policy().equals(source.policy()))
            return new AttemptEvidence(failed, reason, true, true, failedAt);
        var outcome = switch (reason) {
            case RECIPIENT_ABSENT -> ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE;
            case RECIPIENT_RESCHEDULED -> ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE;
            case REFUSED -> ContactOutcome.RECIPIENT_REFUSED;
            default -> ContactOutcome.NO_ANSWER;
        };
        var site = switch (reason) {
            case SITE_INACCESSIBLE -> SiteVerification.INACCESSIBLE;
            case WRONG_ADDRESS -> SiteVerification.WRONG_ADDRESS;
            default -> SiteVerification.NOT_VERIFIED;
        };
        return new AttemptEvidence(failed, reason, VerifiedContact.verify(outcome, site), true, failedAt);
    }

    private AttemptEvidence verified(int count, Reason reason) { return evidence(failure(count), reason); }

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
        assertThrows(IllegalArgumentException.class, () -> new NoFailure(release, other, 1));
        assertThrows(IllegalArgumentException.class, () -> new Failed(release, other, 2, attempt, new NoDecision()));
        assertEquals(BLOCKED, review(failure, evidence(failure, Reason.UNREACHABLE), restrictions));
        assertEquals(BLOCKED, review(failure, verified(1, Reason.UNREACHABLE), restrictions));
        assertThrows(IllegalArgumentException.class, () -> new Source(revision(), source.policy(), 0));
        var incompatible = new Source(revision(), new Policy("CUR-07", "2026-12-15"), 2);
        var first = new Failed(release, incompatible, 1, attempt, new NoDecision());
        assertEquals(BLOCKED, review(first, evidence(first, Reason.RECIPIENT_ABSENT), restrictions));
        var wrongLimit = new Source(revision(), source.policy(), 2);
        var mismatched = new Failed(release, wrongLimit, 1, attempt, new NoDecision());
        assertEquals(BLOCKED, review(mismatched, evidence(mismatched, Reason.RECIPIENT_ABSENT), restrictions));
    }

    @Test void refusalNeverNeedsThreeFailuresAndAnAddressRequiresVerification() {
        assertEquals(RETURN_REVIEW, review(failure(1), verified(1, Reason.REFUSED), restrictions));
        assertEquals(ADDRESS_VERIFICATION, review(failure(1), verified(1, Reason.WRONG_ADDRESS), restrictions));
        assertEquals(ADDRESS_VERIFICATION, review(failure(3), verified(3, Reason.WRONG_ADDRESS), restrictions));
        assertThrows(NullPointerException.class, () -> verified(1, null));
    }

    @Test void anOpenReleaseCanHavePreviousAttemptsButNeverProvesFailure() {
        var next = new Release(parcel, revision(), randomUUID(), randomUUID(), 4);
        var open = new NoFailure(next, source, 2);
        assertEquals(2, open.confirmedAttempts());
        assertEquals(BLOCKED, review(open, verified(1, Reason.UNREACHABLE), restrictions));
        assertThrows(IllegalArgumentException.class, () -> new NoFailure(next, source, 3));
        var otherRelease = new Failed(next, source, 2, attempt, new NoDecision());
        assertEquals(BLOCKED, review(failure(2), evidence(otherRelease, Reason.UNREACHABLE), restrictions));
    }

    @Test void missingSourceOrDecisionIsNeverASubstituteForVerifiedAbsence() {
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) {
            assertEquals(BLOCKED, review(new Unavailable(reason), verified(1, Reason.UNREACHABLE), restrictions));
            assertEquals(BLOCKED, review(failure(1), verified(1, Reason.UNREACHABLE), new DeliveryRestrictionReads.Unavailable(reason)));
        }
        assertEquals(BLOCKED, review(null, verified(1, Reason.UNREACHABLE), restrictions));
        assertEquals(BLOCKED, review(failure(1), null, restrictions));
        var failed = failure(1);
        var absent = Reason.RECIPIENT_ABSENT;
        assertThrows(NullPointerException.class, () -> new AttemptEvidence(failed, absent, true, true, null));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failed, absent, false, true, failedAt));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failed, absent, true, false, failedAt));
        var current = evidence(failed, absent);
        assertEquals(failedAt, current.failedAt());
        assertEquals("AttemptEvidence[redacted]", current.toString());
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
        var otherRevision = new Failed(release, source, 1, stale, new NoDecision());
        assertEquals(BLOCKED, review(failure(1), evidence(otherRevision, Reason.RECIPIENT_ABSENT), restrictions));
        var wrong = new Decision(revision(), stale, Kind.RETURN_REVIEW);
        assertThrows(IllegalArgumentException.class, () -> new Failed(release, source, 1, attempt, wrong));
        var original = new Decision(revision(), attempt, Kind.RETURN_REVIEW);
        var decided = new Failed(release, source, 1, attempt, original);
        assertEquals(BLOCKED, review(decided, verified(1, Reason.UNREACHABLE), restrictions));
    }

    @Test void inconsistentCountOrPolicyHistoryIsBlockedEvenForReturnReview() {
        assertEquals(BLOCKED, review(failure(1), verified(3, Reason.REFUSED), restrictions));
        var changed = new Source(new Revision(source.history().id(), 2), source.policy(), 3);
        var current = evidence(new Failed(release, changed, 1, attempt, new NoDecision()), Reason.UNREACHABLE);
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
            var current = evidence(failed, Reason.RECIPIENT_ABSENT);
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

    @Test void contactAndSiteIndependentlyEstablishTheSourceOfAbsence() {
        var first = currentFailure(1);
        var direct = VerifiedContact.verify(ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE, SiteVerification.NOT_VERIFIED);
        assertEquals(AbsenceSource.RECIPIENT, direct.absenceSource().orElseThrow());
        assertEquals(REATTEMPT_REVIEW, reviewCurrent(first,
                new AttemptEvidence(first, Reason.RECIPIENT_ABSENT, direct, true, failedAt), restrictions, failedAt));
        var onsite = SiteVerification.VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT;
        for (var outcome : new ContactOutcome[]{ContactOutcome.NO_ANSWER, ContactOutcome.CONNECTION_FAILED,
                ContactOutcome.REACHED_WITHOUT_CONFIRMATION}) {
            var proof = VerifiedContact.verify(outcome, onsite);
            assertEquals(AbsenceSource.COURIER_ON_SITE, proof.absenceSource().orElseThrow());
            var verified = new AttemptEvidence(first, Reason.RECIPIENT_ABSENT, proof, true, failedAt);
            assertEquals(REATTEMPT_REVIEW, reviewCurrent(first, verified, restrictions, failedAt.plusSeconds(86399)));
            assertEquals(HAND_BACK_REQUEST_ONLY, reviewCurrent(first, verified, restrictions, failedAt.plusSeconds(86400)));
            assertEquals("VerifiedContact[redacted]", proof.toString());
        }
        assertNotEquals(VerifiedContact.verify(ContactOutcome.NO_ANSWER, onsite),
                VerifiedContact.verify(ContactOutcome.CONNECTION_FAILED, onsite));
    }

    @Test void unansweredContactClosedDoorAndSiteExceptionsNeverStandInForAbsence() {
        var first = currentFailure(1);
        for (var outcome : new ContactOutcome[]{ContactOutcome.NO_ANSWER, ContactOutcome.CONNECTION_FAILED}) {
            for (var site : new SiteVerification[]{SiteVerification.NOT_VERIFIED, SiteVerification.CLOSED_DOOR_ONLY,
                    SiteVerification.WRONG_ADDRESS, SiteVerification.INACCESSIBLE}) {
                var contact = VerifiedContact.verify(outcome, site);
                var expected = switch (site) {
                    case WRONG_ADDRESS -> Reason.WRONG_ADDRESS;
                    case INACCESSIBLE -> Reason.SITE_INACCESSIBLE;
                    default -> Reason.UNREACHABLE;
                };
                assertTrue(contact.absenceSource().isEmpty());
                var actual = new AttemptEvidence(first, expected, contact, true, failedAt);
                assertEquals(BLOCKED, reviewCurrent(first, actual, restrictions, failedAt));
                for (var wrong : Reason.values()) {
                    if (wrong != expected) assertThrows(IllegalArgumentException.class,
                            () -> new AttemptEvidence(first, wrong, contact, true, failedAt));
                }
            }
            var unclear=VerifiedContact.verify(outcome, SiteVerification.ADDRESS_UNCLEAR);
            assertTrue(unclear.absenceSource().isEmpty());
            assertEquals(BLOCKED, reviewCurrent(first, new AttemptEvidence(first,Reason.INCOMPLETE_ADDRESS,
                    unclear,true,failedAt),restrictions,failedAt));
        }
    }

    @Test void reschedulingAndRefusalRequireTheirOwnRecipientConfirmation() {
        var first = currentFailure(1);
        for (var outcome : new ContactOutcome[]{ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE, ContactOutcome.RECIPIENT_REFUSED}) {
            var proof = VerifiedContact.verify(outcome, SiteVerification.NOT_VERIFIED);
            var expected = outcome == ContactOutcome.RECIPIENT_REFUSED ? Reason.REFUSED : Reason.RECIPIENT_RESCHEDULED;
            assertTrue(proof.absenceSource().isEmpty());
            for (var reason : Reason.values()) {
                if (reason == expected) {
                    var evidence = new AttemptEvidence(first, reason, proof, true, failedAt);
                    assertEquals(reason == Reason.REFUSED ? HAND_BACK_REQUEST_ONLY : REATTEMPT_REVIEW,
                            reviewCurrent(first, evidence, restrictions, failedAt));
                } else assertThrows(IllegalArgumentException.class,
                        () -> new AttemptEvidence(first, reason, proof, true, failedAt));
            }
            assertThrows(IllegalArgumentException.class, () -> VerifiedContact.verify(outcome, SiteVerification.INACCESSIBLE));
            assertThrows(IllegalArgumentException.class, () -> VerifiedContact.verify(outcome, SiteVerification.WRONG_ADDRESS));
        }
    }

    @Test void missingContactAndLegacyBooleanCannotAuthorizeANewCohort() {
        var first = currentFailure(1);
        assertThrows(NullPointerException.class, () -> VerifiedContact.verify(null, SiteVerification.NOT_VERIFIED));
        assertThrows(NullPointerException.class, () -> VerifiedContact.verify(ContactOutcome.NO_ANSWER, null));
        assertThrows(IllegalArgumentException.class, () -> VerifiedContact.verify(
                ContactOutcome.REACHED_WITHOUT_CONFIRMATION, SiteVerification.NOT_VERIFIED));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(first, Reason.RECIPIENT_ABSENT, null, true, failedAt));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(first, Reason.RECIPIENT_ABSENT, true, true, failedAt));
        var proof = VerifiedContact.verify(ContactOutcome.NO_ANSWER, SiteVerification.VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT);
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(first, Reason.RECIPIENT_ABSENT, proof, false, failedAt));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failure(1), Reason.RECIPIENT_ABSENT, proof, true, failedAt));
        var old = verified(1, Reason.RECIPIENT_ABSENT);
        assertTrue(old.verifiedContact());
        assertTrue(old.contact().absenceSource().isEmpty());
        assertEquals(REATTEMPT_REVIEW, review(old.failure(), old, restrictions));
    }

    private final CourierDeliveryCompletions.Reference assigned =
            new CourierDeliveryCompletions.Reference(release.assignment().id(), release.assignment().version());
    private final Object transaction = new Object();

    private final class CompletionView implements CourierDeliveryCompletions.View {
        private final CourierDeliveryCompletions.Detail detail;
        private int checks;
        private boolean revoked;

        CompletionView(CourierDeliveryCompletions.Detail detail) { this.detail = detail; }

        public CourierDeliveryCompletions.Detail detail() {
            assertEquals(1, checks);
            return detail;
        }

        public void requireCurrent(Object resource) {
            assertSame(transaction, resource);
            if (++checks > 1 && revoked) throw new IllegalStateException("REVOKED");
        }
    }

    @Test void acceptedPodBlocksFailureEvenBeforeDeliveredIsCommitted() {
        var pending = new CompletionView(new CourierDeliveryCompletions.Detail(assigned, parcel, 1, State.NONE, null, null));
        assertTrue(completionOpenForFailure(pending, transaction, assigned, parcel, 1));
        assertEquals(2, pending.checks);
        var accepted = new CompletionView(new CourierDeliveryCompletions.Detail(assigned, parcel, 1, State.NONE, randomUUID(), null));
        assertFalse(completionOpenForFailure(accepted, transaction, assigned, parcel, 1));
        assertEquals(2, accepted.checks);
        var delivered = new CompletionView(new CourierDeliveryCompletions.Detail(assigned, parcel, 2,
                State.DELIVERED, randomUUID(), failedAt));
        assertFalse(completionOpenForFailure(delivered, transaction, assigned, parcel, 2));
        assertFalse(completionOpenForFailure(new CompletionView(null), transaction, assigned, parcel, 1));
        assertFalse(completionOpenForFailure(null, transaction, assigned, parcel, 1));
    }

    @Test void secondAttemptRequiresLiveCompletionOfTheExactCurrentAssignmentAndParcel() {
        var next = new CourierDeliveryCompletions.Reference(randomUUID(), 1);
        var detail = new CourierDeliveryCompletions.Detail(next, parcel, 1, State.NONE, null, null);
        assertTrue(completionOpenForFailure(new CompletionView(detail), transaction, next, parcel, 1));
        assertFalse(completionOpenForFailure(new CompletionView(detail), transaction, assigned, parcel, 1));
        var stale = new CourierDeliveryCompletions.Reference(next.assignmentId(), 2);
        assertFalse(completionOpenForFailure(new CompletionView(detail), transaction, stale, parcel, 1));
        assertFalse(completionOpenForFailure(new CompletionView(detail), transaction, next, parcel, 2));
        for (var other : new Binding[]{new Binding(randomUUID(), parcel.shipmentId()), new Binding(parcel.parcelId(), randomUUID())})
            assertFalse(completionOpenForFailure(new CompletionView(detail), transaction, next, other, 1));
        var revoked = new CompletionView(detail);
        revoked.revoked = true;
        assertThrows(IllegalStateException.class, () -> completionOpenForFailure(revoked, transaction, next, parcel, 1));
    }

    private Failed currentFailure(int count) {
        var history = new Source(revision(), new Policy("CUR-07", "2026-12-15"), 2);
        return new Failed(release, history, count, attempt, new NoDecision());
    }

    @Test void newCohortRetryClosesExactlyAtTwentyFourHoursAfterTheFirstFailure() {
        var first = currentFailure(1);
        var deadline = failedAt.plusSeconds(86_400);
        for (var reason : new Reason[]{Reason.RECIPIENT_ABSENT, Reason.RECIPIENT_RESCHEDULED}) {
            var proof = evidence(first, reason);
            assertEquals(BLOCKED, reviewCurrent(first, proof, restrictions, null));
            assertEquals(BLOCKED, reviewCurrent(first, proof, restrictions, failedAt.minusNanos(1)));
            assertEquals(REATTEMPT_REVIEW, reviewCurrent(first, proof, restrictions, failedAt));
            assertEquals(REATTEMPT_REVIEW, reviewCurrent(first, proof, restrictions, deadline.minusNanos(1)));
            assertEquals(HAND_BACK_REQUEST_ONLY, reviewCurrent(first, proof, restrictions, deadline));
            assertEquals(HAND_BACK_REQUEST_ONLY, reviewCurrent(first, proof, restrictions, deadline.plusSeconds(1)));
        }
    }

    @Test void refusalAndSecondFailureOnlyAllowAHandbackRequest() {
        var first = currentFailure(1);
        var second = currentFailure(2);
        assertEquals(HAND_BACK_REQUEST_ONLY, reviewCurrent(first, evidence(first, Reason.REFUSED), restrictions, failedAt));
        assertEquals(HAND_BACK_REQUEST_ONLY, reviewCurrent(second, evidence(second, Reason.RECIPIENT_ABSENT),
                restrictions, failedAt));
        assertThrows(IllegalArgumentException.class, () -> currentFailure(3));
        for (var reason : new Reason[]{Reason.UNREACHABLE, Reason.WRONG_ADDRESS})
            assertEquals(BLOCKED, reviewCurrent(first, evidence(first, reason), restrictions, failedAt));
    }

    @Test void newPolicyRejectsOldHistoryStaleAttemptsAndBlockedOrMissingRestrictions() {
        var first = currentFailure(1);
        var proof = evidence(first, Reason.RECIPIENT_ABSENT);
        var hold = new Check(DeliveryRestrictionReads.Disposition.BLOCKING, DeliveryRestrictionReads.Reason.ACTIVE_HOLD);
        assertEquals(BLOCKED, reviewCurrent(first, proof, facts(parcel, hold), failedAt));
        assertEquals(BLOCKED, reviewCurrent(first, proof, facts(new Binding(randomUUID(), parcel.shipmentId()), clear), failedAt));
        assertEquals(BLOCKED, reviewCurrent(first, proof, null, failedAt));
        assertEquals(BLOCKED, reviewCurrent(first, null, restrictions, failedAt));
        assertEquals(BLOCKED, reviewCurrent(currentFailure(1), proof, restrictions, failedAt));
        var stale = new Failed(release, first.source(), 1, revision(), new NoDecision());
        assertEquals(BLOCKED, reviewCurrent(stale, proof, restrictions, failedAt));
        var decided = new Failed(release, first.source(), 1, attempt,
                new Decision(revision(), attempt, Kind.REATTEMPT_APPROVED));
        assertEquals(BLOCKED, reviewCurrent(decided, evidence(decided, Reason.RECIPIENT_ABSENT), restrictions, failedAt));
        assertEquals(BLOCKED, reviewCurrent(failure(1), verified(1, Reason.RECIPIENT_ABSENT), restrictions, failedAt));
        var incompatible = new Failed(release, new Source(revision(), first.source().policy(), 3), 1, attempt, new NoDecision());
        assertEquals(BLOCKED, reviewCurrent(incompatible, evidence(incompatible, Reason.RECIPIENT_ABSENT), restrictions, failedAt));
        assertEquals(BLOCKED, review(failure(1), verified(1, Reason.RECIPIENT_RESCHEDULED), restrictions));
    }

    private final Revision request = revision(), station = revision();

    private Item handbackItem(Failed failed) {
        return new Item(failed.release(), failed.attempt(), failed.source().history());
    }

    private Designation designation(Item... items) {
        return new Designation(request, station, parcel.shipmentId(), release.courierId(), List.of(items));
    }

    @Test void handbackRequiresAnIndependentCurrentRequestAndStationVersion() {
        var failed = currentFailure(1);
        var locked = designation(handbackItem(failed));
        var retained = Map.of(parcel, evidence(failed, Reason.REFUSED));
        assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station, null, retained));
        for (var wrong : List.of(revision(), new Revision(request.id(), 2)))
            assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(wrong, station, locked, retained));
        for (var wrong : List.of(revision(), new Revision(station.id(), 2)))
            assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, wrong, locked, retained));
        var current = assertInstanceOf(HandbackRequestReads.Current.class, handback(request, station, locked, retained));
        assertEquals(locked, current.designation());
        assertEquals(retained, current.evidence());
        assertThrows(UnsupportedOperationException.class, current.evidence()::clear);
    }

    @Test void handbackRetainsOnlyTheDesignatedSubsetAndRejectsMixedBindings() {
        var first = currentFailure(1);
        var proof = evidence(first, Reason.REFUSED);
        var a = handbackItem(first);
        var sibling = new Binding(randomUUID(), parcel.shipmentId());
        var other = new Release(sibling, release.assignment(), release.courierId(), randomUUID(), 2);
        var b = new Item(other, revision(), revision());
        var second = new Failed(other, new Source(b.history(), first.source().policy(), 2), 1, b.attempt(), new NoDecision());
        var both = Map.of(parcel, proof, sibling, evidence(second, Reason.REFUSED));
        assertEquals(designation(a, b), designation(b, a));
        assertInstanceOf(HandbackRequestReads.Current.class, handback(request, station, designation(b, a), both));
        assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station, designation(a), both));
        assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station, designation(a, b), Map.of(parcel, proof)));
        assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station, designation(b), Map.of(sibling, proof)));
        assertThrows(IllegalArgumentException.class, () -> designation());
        assertThrows(IllegalArgumentException.class, () -> designation(a, a));
        assertThrows(IllegalArgumentException.class, () -> designation(a, new Item(other, a.attempt(), b.history())));
        assertThrows(IllegalArgumentException.class, () -> new Designation(request, station, randomUUID(), release.courierId(), List.of(a)));
        assertThrows(IllegalArgumentException.class, () -> new Designation(request, station, parcel.shipmentId(), randomUUID(), List.of(a)));
    }

    @Test void handbackRejectsReplacedAttemptsHistoryMovementOrAssignment() {
        var second = currentFailure(2);
        var proof = Map.of(parcel, evidence(second, Reason.RECIPIENT_ABSENT));
        var item = handbackItem(second);
        var changedAssignment = new Release(parcel, revision(), release.courierId(), release.movementId(), 2);
        var changedMovement = new Release(parcel, release.assignment(), release.courierId(), randomUUID(), 2);
        var changedHolder = new Release(parcel, release.assignment(), release.courierId(), release.movementId(), 3);
        for (var changed : List.of(new Item(release, new Revision(attempt.id(), 2), item.history()),
                new Item(release, attempt, new Revision(item.history().id(), 2)),
                new Item(changedAssignment, attempt, item.history()), new Item(changedMovement, attempt, item.history()),
                new Item(changedHolder, attempt, item.history())))
            assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station, designation(changed), proof));
        assertInstanceOf(HandbackRequestReads.Current.class, handback(request, station, designation(item), proof));
    }

    @Test void handbackNeverUpgradesLegacyPolicyOrReusesAReattemptApproval() {
        var old = failure(1);
        var first = currentFailure(1);
        var approved = new Failed(release, first.source(), 1, attempt, new Decision(revision(), attempt, Kind.REATTEMPT_APPROVED));
        for (var invalid : List.of(old, approved))
            assertInstanceOf(HandbackRequestReads.Unavailable.class, handback(request, station,
                    designation(handbackItem(invalid)), Map.of(parcel, evidence(invalid, Reason.RECIPIENT_ABSENT))));
    }

    private HandbackDesignationEvidence scope(Object tx, Failed failed) {
        var proof = mock(HandbackDesignationEvidence.class);
        when(proof.requireAssignedStation(tx, failed.release(), failed.attempt(), failed.source().history()))
                .thenReturn(station);
        return proof;
    }

    @Test void automaticDesignationAtExactCutoffBindsOnlyTheCurrentAssignmentStation() {
        var tx = new Object();
        var failed = currentFailure(1);
        var proof = scope(tx, failed);
        var input = Map.of(parcel, new Candidate(failed, evidence(failed, Reason.RECIPIENT_ABSENT), restrictions));
        var cutoff = failedAt.plusSeconds(86400);
        assertThrows(IllegalStateException.class, () -> designate(tx, request, input, proof, cutoff.minusNanos(1)));
        verify(proof, never()).requireAssignedStation(any(), any(), any(), any());
        assertEquals(designation(handbackItem(failed)), designate(tx, request, input, proof, cutoff));
        verify(proof).requireReceivingStation(tx, station);
        var changed = new Failed(release, failed.source(), 1, attempt,
                new Decision(revision(), attempt, Kind.REATTEMPT_APPROVED));
        assertThrows(IllegalStateException.class, () -> designate(tx, request,
                Map.of(parcel, new Candidate(changed, evidence(changed, Reason.RECIPIENT_ABSENT), restrictions)),
                proof, cutoff));
    }

    @Test void refusesUnavailableStationRestrictionStaleHistoryAndLateRevocation() {
        var tx = new Object();
        var failed = currentFailure(1);
        var refused = evidence(failed, Reason.REFUSED);
        var input = Map.of(parcel, new Candidate(failed, refused, restrictions));
        var proof = scope(tx, failed);
        assertEquals(station, designate(tx, request, input, proof, failedAt).station());
        assertThrows(IllegalStateException.class, () -> designate(tx, request, input, scope(tx, currentFailure(1)), failedAt));
        var blocked = facts(parcel, new Check(DeliveryRestrictionReads.Disposition.BLOCKING,
                DeliveryRestrictionReads.Reason.ACTIVE_HOLD));
        assertThrows(IllegalStateException.class, () -> designate(tx, request,
                Map.of(parcel, new Candidate(failed, refused, blocked)), proof, failedAt));
        doThrow(SecurityException.class).when(proof).requireReceivingStation(tx, station);
        assertThrows(SecurityException.class, () -> designate(tx, request, input, proof, failedAt));
        var revoked = scope(tx, failed);
        doNothing().doThrow(SecurityException.class).when(revoked).requireCurrent(tx);
        assertThrows(SecurityException.class, () -> designate(tx, request, input, revoked, failedAt));
    }

    @Test void secondAttemptKeepsMovementAndMixedStationVersionsCannotFormOneHandback() {
        var tx = new Object();
        var another = new Binding(randomUUID(), parcel.shipmentId());
        var second = new Release(another, revision(), release.courierId(), release.movementId(), 2);
        var a = currentFailure(1);
        var b = new Failed(second, currentFailure(2).source(), 2, revision(), new NoDecision());
        var proof = scope(tx, a);
        when(proof.requireAssignedStation(tx, second, b.attempt(), b.source().history())).thenReturn(station,
                new Revision(station.id(), station.version() + 1));
        var input = Map.of(parcel, new Candidate(a, evidence(a, Reason.REFUSED), restrictions),
                another, new Candidate(b, evidence(b, Reason.RECIPIENT_RESCHEDULED), facts(another, clear)));
        assertEquals(designation(handbackItem(a), handbackItem(b)), designate(tx, request, input, proof, failedAt));
        assertThrows(IllegalStateException.class, () -> designate(tx, request, input, proof, failedAt));
    }
}
