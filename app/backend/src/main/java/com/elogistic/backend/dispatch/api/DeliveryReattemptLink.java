package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.DeliveryRestrictionReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * CUR-07: one parcel on a new assignment, still held from the original release.
 * Internal observations only. Matching these values never grants admission, POD or
 * custody rights. The issuer must protect all owning sources through commit.
 */
public record DeliveryReattemptLink(CurrentDeliveryFacts.ActiveAssignment next,
                                    Instant assignedAt, UUID originalOpsConfirmationKey,
                                    FailedDeliveryReads.AttemptEvidence approvalEvidence) {
    public static final DeliveryRestrictionReads.Policy POLICY =
            new DeliveryRestrictionReads.Policy("CUR-07", "2026-12-15");
    public static final Duration WINDOW = Duration.ofHours(24);
    public static final int MAX_ATTEMPTS = 2;

    public DeliveryReattemptLink {
        Objects.requireNonNull(next);
        Objects.requireNonNull(assignedAt);
        Objects.requireNonNull(approvalEvidence);
        var failed = approvalEvidence.failure();
        var original = failed.release();
        var reason = approvalEvidence.reason();
        if (originalOpsConfirmationKey == null || originalOpsConfirmationKey.equals(new UUID(0, 0))
                || !POLICY.equals(failed.source().policy()) || failed.source().maxAttempts() != MAX_ATTEMPTS
                || failed.confirmedAttempts() != 1
                || !(failed.disposition() instanceof FailedDeliveryReads.Decision decision)
                || decision.kind() != FailedDeliveryReads.Kind.REATTEMPT_APPROVED
                || (reason != FailedDeliveryReads.Reason.RECIPIENT_ABSENT
                    && reason != FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED)
                || assignedAt.isBefore(approvalEvidence.failedAt())
                || Duration.between(approvalEvidence.failedAt(), assignedAt).compareTo(WINDOW) >= 0
                || next.id().equals(original.assignment().id()) || !next.courierId().equals(original.courierId())) {
            throw new IllegalArgumentException("INVALID_REATTEMPT_LINK");
        }
    }

    /** The original, independently retained full load and Ops receipt. No current sibling reads. */
    public boolean matchesHistory(StationDeliveryRelease.Load originalLoad, StationDeliveryRelease.Result ops) {
        if (originalLoad == null || ops == null) return false;
        var release = approvalEvidence.failure().release();
        var workspace = ops.workspace();
        var completed = workspace.completed();
        var receipt = ops.receipt();
        // Workspace guarantees unique scans within its load. Equal counts require the complete set.
        return workspace.side() == StationDeliveryRelease.Side.OPS
                && receipt.operation() == StationDeliveryRelease.Operation.CONFIRM
                && originalOpsConfirmationKey.equals(receipt.operationId())
                && receipt.assignmentId().equals(release.assignment().id())
                && receipt.assignmentVersion() == release.assignment().version()
                && workspace.courierConfirmed() && workspace.opsConfirmed() && completed != null
                && completed.movementId().equals(release.movementId())
                && !completed.confirmedAt().isAfter(approvalEvidence.failedAt())
                && originalLoad.reference().equals(workspace.load().reference())
                && originalLoad.siteId().equals(workspace.load().siteId())
                && originalLoad.courierId().equals(workspace.load().courierId())
                && Set.copyOf(originalLoad.items()).equals(Set.copyOf(workspace.load().items()))
                && originalLoad.siteId().equals(next.siteId()) && originalLoad.courierId().equals(next.courierId())
                && workspace.scans().parcelIds().size() == originalLoad.items().size()
                && originalLoad.items().stream().anyMatch(item -> item.binding().equals(release.binding())
                        && item.custodyVersion() == release.custodyVersion() - 1);
    }

    /** After the second failure, compare retained approval history, never authorize another command. */
    public boolean matchesHandback(CurrentDeliveryFacts.ActiveAssignment effective,
            FailedDeliveryReads.AttemptEvidence evidence, StationDeliveryRelease.Load load,
            StationDeliveryRelease.Result receipt) {
        return matchesAttempts(effective, evidence) && matchesHistory(load, receipt);
    }

    @Override public String toString() { return "DeliveryReattemptLink[redacted]"; }

    /** The Station owner checks the complete archived load, receipt and audit in the
     * original transaction. No sibling details leave that boundary. */
    @FunctionalInterface
    public interface OriginalRelease {
        void requireOriginalRelease(Object resource, DeliveryReattemptLink link,
                                    FailedDeliveryReads.AttemptEvidence second);
    }

    /** V93/V94/V95 TEST. Use only inside the current Orders and unused-key callbacks.
     * The decision at v3 and handback at v5 must be revisions of the same history. */
    public void requireHandback(Object resource, CurrentDeliveryFacts.ActiveAssignment effective,
                                FailedDeliveryReads.AttemptEvidence second, OriginalRelease owner) {
        var first = approvalEvidence.failure();
        var source = first.source().history();
        if (resource == null || owner == null || !matchesAttempts(effective, second)
                || first.attempt().version() != 1 || source.version() != 3
                || !(first.disposition() instanceof FailedDeliveryReads.Decision approved)
                || approved.reference().version() != 3 || next.version() != 1
                || second.failure().attempt().version() != 1
                || !(second.failure().disposition() instanceof FailedDeliveryReads.NoDecision)
                || !new FailedDeliveryReads.Revision(source.id(), 5).equals(second.failure().source().history())
                || !POLICY.equals(second.failure().source().policy())
                || second.failure().source().maxAttempts() != MAX_ATTEMPTS)
            throw new IllegalStateException("REATTEMPT_HISTORY_UNAVAILABLE");
        owner.requireOriginalRelease(resource, this, second);
    }

    private boolean matchesAttempts(CurrentDeliveryFacts.ActiveAssignment effective,
                                    FailedDeliveryReads.AttemptEvidence evidence) {
        if (evidence == null || !next.equals(effective) || assignedAt.isAfter(evidence.failedAt())) return false;
        var first = approvalEvidence.failure();
        var failed = evidence.failure();
        var release = failed.release();
        return failed.confirmedAttempts() == MAX_ATTEMPTS && !first.attempt().id().equals(failed.attempt().id())
                && next.id().equals(release.assignment().id()) && next.version() == release.assignment().version()
                && next.courierId().equals(release.courierId()) && first.release().binding().equals(release.binding())
                && first.release().movementId().equals(release.movementId())
                && first.release().custodyVersion() == release.custodyVersion();
    }

    /** Physical source for just this parcel, separate from the archived release of the load. */
    public record Possession(StationParcelReads.Binding binding, UUID courierId, UUID movementId, long custodyVersion) {}

    /** Reject the old command even if its original receipt still matches. */
    public boolean matchesForCommand(StationDeliveryRelease.Reference command, StationParcelReads.Binding requested,
                                     StationDeliveryRelease.Load originalLoad, StationDeliveryRelease.Result ops,
                                     CurrentDeliveryFacts.ParcelFact fact, Possession holder,
                                     FailedDeliveryReads.View orders, Object physicalResource) {
        if (command == null || fact == null || holder == null || orders == null || physicalResource == null
                || !matchesHistory(originalLoad, ops)) return false;
        var release = approvalEvidence.failure().release();
        if (!next.id().equals(command.assignmentId()) || next.version() != command.assignmentVersion()
                || !release.binding().equals(requested) || !requested.equals(fact.binding())
                || !(fact.assignment() instanceof CurrentDeliveryFacts.Present<?> active)
                || !next.equals(active.value()) || !(fact.terminalDelivery() instanceof CurrentDeliveryFacts.None<?>)
                || !requested.equals(holder.binding()) || !next.courierId().equals(holder.courierId())
                || !release.movementId().equals(holder.movementId())
                || release.custodyVersion() != holder.custodyVersion()) return false;

        orders.requireCurrent(physicalResource);
        boolean matches = approvalEvidence.failure().equals(orders.result())
                && orders.evidence().filter(approvalEvidence::equals).isPresent();
        orders.requireCurrent(physicalResource);
        return matches;
    }
}
