package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts;
import com.elogistic.backend.dispatch.api.DeliveryAssignments;
import com.elogistic.backend.dispatch.api.ReleasedDeliveryAssignments;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.domain.DeliveryReattemptPolicy.Review;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.DeliveryReattemptPolicy.Decision.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.Reason.*;
import static com.elogistic.backend.dispatch.internal.domain.DeliveryReattemptPolicy.evaluate;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DeliveryReattemptPolicyTests {
    private final Instant first = Instant.parse("2026-12-15T05:00:00Z");
    private final UUID courier = UUID.randomUUID(), station = UUID.randomUUID(), movement = UUID.randomUUID();
    private final StationParcelReads.Binding parcel = new StationParcelReads.Binding(UUID.randomUUID(), UUID.randomUUID());
    private final Revision assignment = new Revision(UUID.randomUUID(), 3), attempt = new Revision(UUID.randomUUID(), 1);
    private final Source source = new Source(new Revision(UUID.randomUUID(), 7),
            new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-15"), 2);
    private final Release release = new Release(parcel, assignment, courier, movement, 5);
    private final Failed failed = new Failed(release, source, 1, attempt, new NoDecision());
    private final AttemptEvidence absent = evidence(failed);
    private final ReleasedDeliveryAssignments.Snapshot held = possession(courier, parcel, movement, 5);
    private final CurrentDeliveryFacts.ParcelFact current = new CurrentDeliveryFacts.ParcelFact(parcel,
            new CurrentDeliveryFacts.Present<>(new CurrentDeliveryFacts.ActiveAssignment(assignment.id(), courier, station, 3)),
            new CurrentDeliveryFacts.None<>());
    private final DeliveryRestrictionReads.Check clear = new DeliveryRestrictionReads.Check(
            DeliveryRestrictionReads.Disposition.CLEAR, DeliveryRestrictionReads.Reason.NONE);
    private final DeliveryRestrictionReads.Result restrictions = restrictions(parcel, clear);

    private AttemptEvidence evidence(Failed item) {
        return new AttemptEvidence(item, RECIPIENT_ABSENT, VerifiedContact.verify(
                ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE, SiteVerification.NOT_VERIFIED), true, first);
    }

    private DeliveryRestrictionReads.Result restrictions(StationParcelReads.Binding binding, DeliveryRestrictionReads.Check hold) {
        return new DeliveryRestrictionReads.Available(new DeliveryRestrictionReads.Snapshot(binding, UUID.randomUUID(), 1,
                new DeliveryRestrictionReads.Policy("restriction", "1"), clear, hold, clear, clear));
    }

    private ReleasedDeliveryAssignments.Snapshot possession(UUID holder, StationParcelReads.Binding item,
                                                            UUID movementId, long version) {
        return new ReleasedDeliveryAssignments.Snapshot(new StationDeliveryRelease.Reference(assignment.id(), 3),
                station, holder, movementId, first.minusSeconds(10), List.of(new DeliveryAssignments.Item(item, version)));
    }

    private Review review(Instant now) {
        return new Review("TEST", station, now, true, held, current, restrictions);
    }

    @Test void onlyTheFirstAbsenceOrRescheduleWithinTheServerWindowCanRetry() {
        var rescheduled = new AttemptEvidence(failed, RECIPIENT_RESCHEDULED, VerifiedContact.verify(
                ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE, SiteVerification.NOT_VERIFIED), true, first);
        var onSite = new AttemptEvidence(failed, RECIPIENT_ABSENT, VerifiedContact.verify(
                ContactOutcome.NO_ANSWER, SiteVerification.VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT), true, first);
        assertEquals(AbsenceSource.RECIPIENT, absent.contact().absenceSource().orElseThrow());
        assertEquals(AbsenceSource.COURIER_ON_SITE, onSite.contact().absenceSource().orElseThrow());
        for (var proof : List.of(absent, rescheduled, onSite)) {
            assertEquals(REATTEMPT_REVIEW, evaluate(review(first.plusSeconds(86400).minusNanos(1)), failed, proof, courier));
            assertEquals(HAND_BACK_REQUEST_ONLY, evaluate(review(first.plusSeconds(86400)), failed, proof, courier));
            assertEquals(HAND_BACK_REQUEST_ONLY, evaluate(review(first.plusSeconds(86401)), failed, proof, courier));
            assertEquals(BLOCKED, evaluate(review(first.minusNanos(1)), failed, proof, courier));
        }
        assertEquals(REATTEMPT_REVIEW, evaluate(new Review("LOCAL", station, first, true, held, current, restrictions),
                failed, absent, courier));
    }

    @Test void refusalOrSecondFailureOnlyPermitsRequestingHandback() {
        var refusal = new AttemptEvidence(failed, REFUSED, VerifiedContact.verify(
                ContactOutcome.RECIPIENT_REFUSED, SiteVerification.NOT_VERIFIED), true, first);
        var second = new Failed(release, source, 2, new Revision(UUID.randomUUID(), 1), new NoDecision());
        assertEquals(HAND_BACK_REQUEST_ONLY, evaluate(review(first), failed, refusal, null));
        assertEquals(HAND_BACK_REQUEST_ONLY, evaluate(review(first), second, evidence(second), courier));
        var decided = new Failed(release, source, 1, attempt, new FailedDeliveryReads.Decision(
                new Revision(UUID.randomUUID(), 1), attempt, Kind.REATTEMPT_APPROVED));
        assertEquals(BLOCKED, evaluate(review(first), decided, evidence(decided), courier));
    }

    @Test void aDifferentSiteHolderOrProposedCourierCannotAuthorizeReassignment() {
        var wrongSite = new Review("TEST", UUID.randomUUID(), first, true, held, current, restrictions);
        assertEquals(BLOCKED, evaluate(wrongSite, failed, absent, courier));
        assertEquals(BLOCKED, evaluate(review(first), failed, absent, UUID.randomUUID()));
        assertEquals(BLOCKED, evaluate(review(first), failed, absent, null));
        for (var changed : List.of(possession(UUID.randomUUID(), parcel, movement, 5),
                possession(courier, parcel, UUID.randomUUID(), 5), possession(courier, parcel, movement, 6))) {
            var wrongHolder = new Review("TEST", station, first, true, changed, current, restrictions);
            assertEquals(BLOCKED, evaluate(wrongHolder, failed, absent, courier));
        }
    }

    @Test void staleAssignmentMissingCustodyOrCrossShipmentNeverMatches() {
        var stale = new Release(parcel, new Revision(assignment.id(), 2), courier, movement, 5);
        var previous = new Failed(stale, source, 1, attempt, new NoDecision());
        assertEquals(BLOCKED, evaluate(review(first), previous, evidence(previous), courier));
        for (var other : List.of(new StationParcelReads.Binding(parcel.parcelId(), UUID.randomUUID()),
                                  new StationParcelReads.Binding(UUID.randomUUID(), parcel.shipmentId()))) {
            var changed = new Review("TEST", station, first, true, possession(courier, other, movement, 5), current, restrictions);
            assertEquals(BLOCKED, evaluate(changed, failed, absent, courier));
            var wrong = new Review("TEST", station, first, true, held, current, restrictions(other, clear));
            assertEquals(BLOCKED, evaluate(wrong, failed, absent, courier));
        }
        var missing = new Review("TEST", station, first, true, null, current, restrictions);
        assertEquals(BLOCKED, evaluate(missing, failed, absent, courier));
    }

    @Test void deliveredUnassignedBlockedCodOrUnknownSourcesCannotRetry() {
        var delivered = new CurrentDeliveryFacts.Delivered(UUID.randomUUID(), UUID.randomUUID(), first);
        var closed = new CurrentDeliveryFacts.ParcelFact(parcel, current.assignment(), new CurrentDeliveryFacts.Present<>(delivered));
        var unassigned = new CurrentDeliveryFacts.ParcelFact(parcel, new CurrentDeliveryFacts.None<>(), current.terminalDelivery());
        var hold = new DeliveryRestrictionReads.Check(DeliveryRestrictionReads.Disposition.BLOCKING,
                DeliveryRestrictionReads.Reason.ACTIVE_HOLD);
        for (var wrong : List.of(new Review("LOCAL", station, first, true, held, closed, restrictions),
                new Review("TEST", station, first, true, held, unassigned, restrictions),
                new Review("TEST", station, first, true, held, current, restrictions(parcel, hold)),
                new Review("TEST", station, first, false, held, current, restrictions),
                new Review("PRODUCTION", station, first, true, held, current, restrictions),
                new Review("TEST", station, first, true, held, current, null))) {
            assertEquals(BLOCKED, evaluate(wrong, failed, absent, courier));
        }
        var missing = new Unavailable(DeliveryRestrictionReads.UnavailableReason.SOURCE_INCOMPLETE);
        assertEquals(BLOCKED, evaluate(review(first), missing, absent, courier));
        assertEquals(BLOCKED, evaluate(review(first), new NoFailure(release, source, 1), absent, courier));
    }

    @Test void missingEvidenceOrImpossibleChronologyDoesNotInventAFailure() {
        for (var other : List.of(new Source(source.history(), source.policy(), 3),
                new Source(source.history(), new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-13"), 2))) {
            var older = new Failed(release, other, 1, attempt, new NoDecision());
            assertEquals(BLOCKED, evaluate(review(first), older, evidence(older), courier));
        }
        var changed = new Failed(release, source, 1, new Revision(attempt.id(), 2), new NoDecision());
        assertEquals(BLOCKED, evaluate(review(first), changed, absent, courier));
        assertEquals(BLOCKED, evaluate(review(first), failed, null, courier));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failed, RECIPIENT_ABSENT, false, true, first));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failed, RECIPIENT_ABSENT, true, true, first));
        assertThrows(IllegalArgumentException.class, () -> new AttemptEvidence(failed, RECIPIENT_ABSENT, absent.contact(), false, first));
        var early = new AttemptEvidence(failed, RECIPIENT_ABSENT, absent.contact(), true, first.minusSeconds(11));
        assertEquals(BLOCKED, evaluate(review(first), failed, early, courier));
        for (var site : List.of(SiteVerification.NOT_VERIFIED, SiteVerification.CLOSED_DOOR_ONLY,
                SiteVerification.WRONG_ADDRESS, SiteVerification.INACCESSIBLE)) {
            var contact = VerifiedContact.verify(ContactOutcome.NO_ANSWER, site);
            var reason = switch (site) {
                case WRONG_ADDRESS -> WRONG_ADDRESS;
                case INACCESSIBLE -> SITE_INACCESSIBLE;
                default -> UNREACHABLE;
            };
            assertThrows(IllegalArgumentException.class, () ->
                    new AttemptEvidence(failed, RECIPIENT_ABSENT, contact, true, first));
            var unsupported = new AttemptEvidence(failed, reason, contact, true, first);
            assertEquals(BLOCKED, evaluate(review(first), failed, unsupported, courier));
        }

        Object transaction = new Object();
        class Issued implements FailedDeliveryReads.View {
            int checks;
            boolean revoked;
            Optional<AttemptEvidence> proof = Optional.of(absent);
            public Result result() { return failed; }
            public Optional<AttemptEvidence> evidence() { return proof; }
            public void requireCurrent(Object resource) {
                assertSame(transaction, resource);
                if (++checks == 2 && revoked) throw new IllegalStateException("STALE_SOURCE");
            }
        }
        var issued = new Issued();
        assertEquals(REATTEMPT_REVIEW, DeliveryReattemptPolicy.reviewCurrent(review(first), issued, transaction, courier));
        assertEquals(2, issued.checks);
        issued.proof = Optional.empty();
        assertEquals(BLOCKED, DeliveryReattemptPolicy.reviewCurrent(review(first), issued, transaction, courier));
        var staleView = new Issued();
        staleView.revoked = true;
        assertThrows(IllegalStateException.class, () ->
                DeliveryReattemptPolicy.reviewCurrent(review(first), staleView, transaction, courier));
    }
}
