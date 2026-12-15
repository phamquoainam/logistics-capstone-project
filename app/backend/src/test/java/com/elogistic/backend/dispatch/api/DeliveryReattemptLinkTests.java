package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ActiveAssignment;
import com.elogistic.backend.dispatch.api.CurrentDeliveryFacts.ParcelFact;
import com.elogistic.backend.dispatch.api.DeliveryReattemptLink.Possession;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease.*;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.*;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeliveryReattemptLinkTests {
    private final Instant first = Instant.parse("2026-12-15T08:00:00Z");
    private final UUID site = id(), courier = id(), movement = id(), opsKey = id(), shipment = id();
    private final Binding deliveredA = new Binding(id(), shipment), retryB = new Binding(id(), shipment);
    private final Reference original = new Reference(id(), 3), next = new Reference(id(), 1);
    private final ActiveAssignment active = new ActiveAssignment(next.assignmentId(), courier, site, 1);
    private final Load load = new Load(original, site, courier, List.of(
            new DeliveryAssignments.Item(deliveredA, 7), new DeliveryAssignments.Item(retryB, 4)));
    private final Possession holder = new Possession(retryB, courier, movement, 5);
    private final Release origin = new Release(retryB, new Revision(original.assignmentId(), 3), courier, movement, 5);
    private final Revision attempt = new Revision(id(), 1), approval = new Revision(id(), 2);
    private final Source source = new Source(new Revision(id(), 6), DeliveryReattemptLink.POLICY, 2);
    private final AttemptEvidence proof = evidence(attempt, approval, source);
    private final DeliveryReattemptLink link = new DeliveryReattemptLink(active, first.plusSeconds(120), opsKey, proof);
    private final StationDeliveryRelease.Result receipt = receipt(load, opsKey, movement);
    private final ParcelFact current = new ParcelFact(retryB, new CurrentDeliveryFacts.Present<>(active),
            new CurrentDeliveryFacts.None<>());
    private final Object transaction = new Object();

    private static UUID id() { return UUID.randomUUID(); }

    private AttemptEvidence evidence(Revision failed, Revision decision, Source history) {
        var disposition = new Decision(decision, failed, Kind.REATTEMPT_APPROVED);
        return new AttemptEvidence(new Failed(origin, history, 1, failed, disposition),
                Reason.RECIPIENT_RESCHEDULED, VerifiedContact.verify(ContactOutcome.RECIPIENT_REQUESTED_RESCHEDULE,
                        SiteVerification.NOT_VERIFIED), true, first);
    }

    private StationDeliveryRelease.Result receipt(Load issued, UUID key, UUID move) {
        var progress = new Progress(issued.bindings().stream().map(Binding::parcelId).toList());
        var workspace = new Workspace(issued, Side.OPS, progress, true, true, new Completed(move, first.minusSeconds(60)), false);
        return new StationDeliveryRelease.Result(workspace,
                new Receipt(key, original.assignmentId(), Operation.CONFIRM, original.assignmentVersion(), false));
    }

    private final class Issued implements FailedDeliveryReads.View {
        AttemptEvidence value = proof;
        FailedDeliveryReads.Result currentResult = proof.failure();
        int checks;
        boolean stale;

        public FailedDeliveryReads.Result result() { return currentResult; }
        public Optional<AttemptEvidence> evidence() { return Optional.ofNullable(value); }
        public void requireCurrent(Object resource) {
            assertSame(transaction, resource);
            if (++checks == 2 && stale) throw new IllegalStateException("REVOKED");
        }
    }

    private boolean matches(Reference command, Binding requested, ParcelFact fact, Possession possession, Issued orders) {
        return link.matchesForCommand(command, requested, load, receipt, fact, possession, orders, transaction);
    }

    @Test void secondAssignmentUsesOriginalMovementOnlyForTheExactUnfinishedParcel() {
        var orders = new Issued();
        assertTrue(matches(next, retryB, current, holder, orders));
        assertEquals(2, orders.checks);
        assertFalse(matches(original, retryB, current, holder, orders));
        assertFalse(matches(new Reference(next.assignmentId(), 2), retryB, current, holder, orders));
        assertFalse(matches(next, deliveredA, current, holder, orders));
        assertFalse(matches(next, new Binding(retryB.parcelId(), id()), current, holder, orders));
        var delivered = new CurrentDeliveryFacts.Delivered(id(), id(), first.plusSeconds(200));
        var terminal = new ParcelFact(retryB, current.assignment(), new CurrentDeliveryFacts.Present<>(delivered));
        assertFalse(matches(next, retryB, terminal, holder, orders));
    }

    @Test void receiptMustMatchTheEntireArchivedLoadAndBothConfirmations() {
        var onlyB = new Load(original, site, courier, List.of(load.items().get(1)));
        assertFalse(link.matchesHistory(load, receipt(onlyB, opsKey, movement)));
        assertFalse(link.matchesHistory(load, receipt(load, id(), movement)));
        assertFalse(link.matchesHistory(load, receipt(load, opsKey, id())));
        assertTrue(link.matchesHistory(new Load(original, site, courier, load.items().reversed()), receipt));
        var partial = new Workspace(load, Side.OPS, new Progress(List.of(retryB.parcelId())),
                true, true, receipt.workspace().completed(), false);
        assertFalse(link.matchesHistory(load, new StationDeliveryRelease.Result(partial, receipt.receipt())));
        var waiting = new Workspace(load, Side.OPS, receipt.workspace().scans(), true, false, null, true);
        assertFalse(link.matchesForCommand(next, retryB, load, new StationDeliveryRelease.Result(waiting, receipt.receipt()),
                current, holder, new Issued(), transaction));
    }

    @Test void changedHolderMovementOrVersionInvalidatesOnlyCurrentUse() {
        for (var changed : List.of(new Possession(retryB, id(), movement, 5),
                new Possession(retryB, courier, id(), 5), new Possession(retryB, courier, movement, 6),
                new Possession(deliveredA, courier, movement, 5))) {
            assertFalse(matches(next, retryB, current, changed, new Issued()));
        }
        assertTrue(link.matchesHistory(load, receipt));
        assertEquals(List.of(deliveredA, retryB), receipt.workspace().load().bindings());
    }

    @Test void approvalMustBeFreshAndCannotReuseTheOriginalAssignmentOrChangeSite() {
        assertThrows(IllegalArgumentException.class, () -> new DeliveryReattemptLink(
                new ActiveAssignment(original.assignmentId(), courier, site, 4), first, opsKey, proof));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryReattemptLink(
                new ActiveAssignment(id(), id(), site, 1), first, opsKey, proof));
        var elsewhere = new ActiveAssignment(next.assignmentId(), courier, id(), 1);
        assertFalse(new DeliveryReattemptLink(elsewhere, first, opsKey, proof).matchesHistory(load, receipt));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryReattemptLink(active, first.minusNanos(1), opsKey, proof));
        assertThrows(IllegalArgumentException.class, () -> new DeliveryReattemptLink(active, first.plusSeconds(86400), opsKey, proof));
        var pending = new Failed(origin, source, 1, attempt, new NoDecision());
        assertThrows(IllegalArgumentException.class, () -> new DeliveryReattemptLink(active, first, opsKey,
                new AttemptEvidence(pending, Reason.RECIPIENT_ABSENT, VerifiedContact.verify(
                        ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE, SiteVerification.NOT_VERIFIED), true, first)));
    }

    @Test void previouslyApprovedFailureDoesNotSurviveNewDecisionHistoryOrAttempt() {
        var reported = new AttemptEvidence(proof.failure(), Reason.RECIPIENT_ABSENT,
                VerifiedContact.verify(ContactOutcome.RECIPIENT_CONFIRMED_ABSENCE, SiteVerification.NOT_VERIFIED), true, first);
        var checked = new AttemptEvidence(proof.failure(), Reason.RECIPIENT_ABSENT,
                VerifiedContact.verify(ContactOutcome.NO_ANSWER, SiteVerification.VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT),
                true, first);
        var approved = new DeliveryReattemptLink(active, first.plusSeconds(120), opsKey, reported);
        var issued = new Issued();
        issued.value = reported;
        assertTrue(approved.matchesForCommand(next, retryB, load, receipt, current, holder, issued, transaction));
        issued.value = checked;
        assertFalse(approved.matchesForCommand(next, retryB, load, receipt, current, holder, issued, transaction));
        for (var other : List.of(evidence(attempt, new Revision(approval.id(), 3), source),
                evidence(new Revision(attempt.id(), 2), approval, source),
                evidence(attempt, approval, new Source(new Revision(source.history().id(), 7), source.policy(), 2)))) {
            var orders = new Issued();
            orders.value = other;
            orders.currentResult = other.failure();
            assertFalse(matches(next, retryB, current, holder, orders));
        }
        var absent = new Issued();
        absent.value = null;
        assertFalse(matches(next, retryB, current, holder, absent));
        var inconsistent = new Issued();
        inconsistent.currentResult = new NoFailure(origin, source, 1);
        assertFalse(matches(next, retryB, current, holder, inconsistent));
        var revoked = new Issued();
        revoked.stale = true;
        assertThrows(IllegalStateException.class, () -> matches(next, retryB, current, holder, revoked));
    }
}
