package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.*;
import com.elogistic.backend.dispatch.api.DeliveryAssignments.Item;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.*;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.*;
import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.StationHandback.Result.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.ContactOutcome.*;
import static com.elogistic.backend.orders.api.FailedDeliveryReads.SiteVerification.*;
import static java.util.UUID.randomUUID;
import static org.junit.jupiter.api.Assertions.*;

class StationHandbackReviewTests {
    private final Object tx = new Object();
    private final Instant first = Instant.parse("2026-12-16T00:00:00Z");
    private final UUID station = randomUUID(), driver = randomUUID(), clerk = randomUUID(), shipment = randomUUID();
    private final UUID movement = randomUUID(), confirmationId = randomUUID(), key = randomUUID();
    private final Binding a = new Binding(randomUUID(), shipment), b = new Binding(randomUUID(), shipment);
    private final ActiveAssignment original = new ActiveAssignment(randomUUID(), driver, station, 3);
    private final ActiveAssignment next = new ActiveAssignment(randomUUID(), driver, station, 1);
    private final Item held = new Item(b, 5);
    private final Revision initialAttempt = new Revision(randomUUID(), 1), secondAttempt = new Revision(randomUUID(), 1);
    private final FailedDeliveryReads.Source history = new FailedDeliveryReads.Source(
            new Revision(randomUUID(), 2), DeliveryReattemptLink.POLICY, 2);
    private final Scan scan = new Scan(randomUUID(), confirmationId, station, clerk, b);
    private final Orders orders = new Orders();
    private boolean revoked;
    private int physicalReads;

    private Release release(ActiveAssignment assignment) {
        return new Release(b, new Revision(assignment.id(), assignment.version()), driver, movement, 5);
    }

    private AttemptEvidence refusal(ActiveAssignment assignment, int count, Revision attempt, Instant at) {
        return new AttemptEvidence(new Failed(release(assignment), history, count, attempt, new NoDecision()),
                Reason.REFUSED, VerifiedContact.verify(RECIPIENT_REFUSED, NOT_VERIFIED), true, at);
    }

    private final class Orders implements FailedDeliveryReads {
        private AttemptEvidence current;
        private FailedDeliveryReads.Result resultOverride;
        private boolean missing, stale;
        private int checks;
        @Override public <T> T read(Access access, Release release, Function<View, T> projection) {
            access.requireCurrent(tx, release);
            return projection.apply(new View() {
                public FailedDeliveryReads.Result result() { return resultOverride == null ? current.failure() : resultOverride; }
                public Optional<AttemptEvidence> evidence() { return missing ? Optional.empty() : Optional.of(current); }
                public void requireCurrent(Object resource) {
                    assertSame(tx, resource);
                    if (++checks > 1 && stale) throw new IllegalStateException("STALE");
                }
            });
        }
    }

    private Reattempt retry(UUID receiptKey, UUID releaseMovement, Instant assignedAt) {
        var decision = new Decision(new Revision(randomUUID(), 1), initialAttempt, Kind.REATTEMPT_APPROVED);
        var approval = new AttemptEvidence(new Failed(release(original), history, 1, initialAttempt, decision),
                Reason.RECIPIENT_RESCHEDULED, VerifiedContact.verify(RECIPIENT_REQUESTED_RESCHEDULE, NOT_VERIFIED),
                true, first);
        var link = new DeliveryReattemptLink(next, assignedAt, key, approval);
        var load = new StationDeliveryRelease.Load(new StationDeliveryRelease.Reference(original.id(), 3),
                station, driver, List.of(new Item(a, 7), new Item(b, 4)));
        var workspace = new StationDeliveryRelease.Workspace(load, StationDeliveryRelease.Side.OPS,
                new StationDeliveryRelease.Progress(List.of(a.parcelId(), b.parcelId())), true, true,
                new StationDeliveryRelease.Completed(releaseMovement, first.minusSeconds(25)), false);
        var receipt = new StationDeliveryRelease.Receipt(receiptKey, original.id(),
                StationDeliveryRelease.Operation.CONFIRM, original.version(), true);
        return new Reattempt(link, load, new StationDeliveryRelease.Result(workspace, receipt));
    }

    private StationHandback.Result check(
            ActiveAssignment assignment, AttemptEvidence designated, Map<Binding, Reattempt> links,
            boolean nonCod, boolean revokeInCallback) {
        var fail = designated.failure().attempt();
        var expected = new Expected(held, movement, fail.id(), fail.version(), assignment);
        var request = new Request(randomUUID(), 1, station, shipment, driver, List.of(expected));
        var confirmation = new Confirmation(confirmationId, request, driver, first.plusSeconds(600));
        var facts = new ParcelFact(b, new Present<>(assignment), new None<>());
        return StationHandbackReview.check("TEST", station, clerk, new Designation(request, nonCod, Map.of(b, designated)),
                confirmation, orders, (resource, release) -> {
                    if (revoked) throw new IllegalStateException("REVOKED");
                    assertSame(tx, resource);
                    assertEquals(designated.failure().release(), release);
                }, tx, () -> {
                    physicalReads++;
                    revoked = revokeInCallback;
                    return new Physical(List.of(new Current(facts, driver, movement, held)), List.of(scan), links);
                });
    }

    @Test void onlyConfirmedNonCodFailureForTheDesignatedParcelCanReachTheStation() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), false, false));
        assertEquals(0, physicalReads);
        assertEquals(EXACT_SET, check(original, failure, Map.of(), true, false));
        assertEquals(1, physicalReads);
        assertEquals(2, orders.checks);
    }

    @Test void missingReplacedAndMismatchedEvidenceStopsBeforePhysicalRead() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        orders.missing = true;
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        orders.missing = false;
        orders.current = refusal(original, 1, new Revision(initialAttempt.id(), 2), first);
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        orders.current = refusal(original, 1, initialAttempt, first.plusSeconds(1));
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        assertEquals(UNAVAILABLE, check(next, failure, Map.of(), true, false));
        assertEquals(0, physicalReads);
    }

    @Test void unavailableOrExplicitNoFailureNeverAllowsReceivingEvenWithAnOldProof() {
        var failure = refusal(original, 1, initialAttempt, first);
        orders.current = failure;
        orders.resultOverride = new NoFailure(release(original), history, 0);
        assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        for (var reason : DeliveryRestrictionReads.UnavailableReason.values()) {
            orders.resultOverride = new FailedDeliveryReads.Unavailable(reason);
            assertEquals(UNAVAILABLE, check(original, failure, Map.of(), true, false));
        }
        assertEquals(0, physicalReads);
    }

    @Test void aPriorApprovalOrFailureAfterTheCourierConfirmationCannotStartAHandback() {
        var approved = retry(key, movement, first.plusSeconds(100)).link().approvalEvidence();
        orders.current = approved;
        assertEquals(UNAVAILABLE, check(original, approved, Map.of(), true, false));
        orders.current = refusal(original, 1, initialAttempt, first.plusSeconds(601));
        assertEquals(UNAVAILABLE, check(original, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
    }

    @Test void secondFailureRequiresTheRealLinkAndOriginalTwoSidedRelease() {
        var failure = refusal(next, 2, secondAttempt, first.plusSeconds(300));
        orders.current = failure;
        var assigned = first.plusSeconds(100);
        assertEquals(EXACT_SET, check(next, failure, Map.of(b, retry(key, movement, assigned)), true, false));
        assertEquals(DELIVERY_CONFLICT, check(next, failure, Map.of(), true, false));
        for (var invalid : List.of(retry(randomUUID(), movement, assigned), retry(key, randomUUID(), assigned),
                retry(key, movement, first.plusSeconds(301)))) {
            assertEquals(DELIVERY_CONFLICT, check(next, failure, Map.of(b, invalid), true, false));
        }
        orders.current = refusal(next, 2, initialAttempt, first.plusSeconds(300));
        assertEquals(DELIVERY_CONFLICT, check(next, orders.current, Map.of(b, retry(key, movement, assigned)), true, false));
    }

    @Test void detectsViewLossAndRevocationAcrossThePhysicalCallback() {
        orders.current = refusal(original, 1, initialAttempt, first);
        orders.stale = true;
        assertThrows(IllegalStateException.class, () -> check(original, orders.current, Map.of(), true, false));
        assertEquals(0, physicalReads);
        orders.stale = false;
        assertThrows(IllegalStateException.class, () -> check(original, orders.current, Map.of(), true, true));
        assertEquals(1, physicalReads);
    }
}
