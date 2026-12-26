package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.CourierDeliveryCompletions.Detail;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.TerminalDeliveryFacts.State;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** BC-077. Dispatch half of requireAssignedStation inside the Orders designation transaction.
 * This proof does not decide disposition, receiving capability, receipt or custody. */
public final class HandbackAssignment implements HandbackStations.Assignments {
    private final Object resource;
    private final Thread thread = Thread.currentThread();
    private final Source source;
    private final FailedDeliveryReads orders;

    public HandbackAssignment(Object resource, Source source, FailedDeliveryReads orders) {
        this.resource = Objects.requireNonNull(resource);
        this.source = Objects.requireNonNull(source);
        this.orders = Objects.requireNonNull(orders);
    }

    public record Retry(DeliveryReattemptLink link, StationDeliveryRelease.Load original,
                        StationDeliveryRelease.Result confirmation) {
        @Override public String toString() { return "Retry[redacted]"; }
    }

    /** Empty retry means the issuer positively verified the first assignment. Missing sources fail closed. */
    public record Locked(CurrentDeliveryFacts.ParcelFact delivery, DeliveryReattemptLink.Possession holder,
                         Detail completion, Optional<Retry> retry) {
        @Override public String toString() { return "Locked[redacted]"; }
    }

    /** Private Workflow issuer. Lock the effective assignment against replacement and retain checks for
     * the operation, principal, non-COD cohort, exact release, lineage, holder, POD and station revision
     * on this connection and thread through commit. No input here originates from a client. */
    public interface Source extends FailedDeliveryReads.Access {
        void requireCurrent(Object resource);
        Locked lock(Object resource, Release release);
        Revision currentStation(Object resource, UUID assignedSiteId);
        /** Register on this physical transaction or fail. A failed check must abort the commit. */
        void beforeCommit(Object resource, Runnable check);
    }

    @Override public void requireCurrent(Object transaction) {
        require(resource == transaction && thread == Thread.currentThread());
        source.requireCurrent(resource);
    }

    @Override public Revision requireAssignedStation(Object transaction, Release release, Revision attempt, Revision history) {
        requireCurrent(transaction);
        require(release != null && attempt != null && history != null);
        source.requireCurrent(resource, release);
        class Projection implements java.util.function.Function<FailedDeliveryReads.View, Revision> {
            boolean open = true;
            Revision issued;
            @Override public Revision apply(FailedDeliveryReads.View view) {
                requireCurrent(transaction);
                require(open);
                open = false;
                issued = resolve(release, attempt, history, view);
                return issued;
            }
        }
        var projection = new Projection();
        try {
            var result = orders.read(source, release, projection);
            requireCurrent(transaction);
            require(result != null && result.equals(projection.issued));
            return result;
        } finally {
            projection.open = false;
        }
    }

    private Revision resolve(Release release, Revision attempt, Revision history, FailedDeliveryReads.View view) {
        require(view != null);
        view.requireCurrent(resource);
        var evidence = view.evidence().orElseThrow(HandbackAssignment::unavailable);
        var failed = evidence.failure();
        require(failed.equals(view.result()) && failed.release().equals(release)
                && failed.attempt().equals(attempt) && failed.source().history().equals(history)
                && failed.disposition() instanceof FailedDeliveryReads.NoDecision
                && DeliveryReattemptLink.POLICY.equals(failed.source().policy())
                && failed.source().maxAttempts() == DeliveryReattemptLink.MAX_ATTEMPTS);

        var locked = source.lock(resource, release);
        require(locked != null && locked.retry() != null);
        var fact = locked.delivery();
        if (fact == null || !release.binding().equals(fact.binding())
                || !(fact.assignment() instanceof CurrentDeliveryFacts.Present<?> present)
                || !(present.value() instanceof CurrentDeliveryFacts.ActiveAssignment active)
                || !(fact.terminalDelivery() instanceof CurrentDeliveryFacts.None<?>)) throw unavailable();
        var assignment = release.assignment();
        var detail = locked.completion();
        require(active.id().equals(assignment.id()) && active.version() == assignment.version()
                && active.courierId().equals(release.courierId())
                && new DeliveryReattemptLink.Possession(release.binding(), release.courierId(),
                        release.movementId(), release.custodyVersion()).equals(locked.holder())
                && detail != null && detail.binding().equals(release.binding())
                && detail.reference().assignmentId().equals(active.id())
                && detail.reference().assignmentVersion() == active.version()
                && detail.state() == State.NONE && detail.acceptedPodId() == null);
        if (failed.confirmedAttempts() == 2) {
            var retry = locked.retry().orElseThrow(HandbackAssignment::unavailable);
            require(retry.link() != null && retry.link().matchesHandback(active, evidence, retry.original(), retry.confirmation()));
        } else {
            require(locked.retry().isEmpty());
        }
        // Resolve the current version by effective Site ID. Neither assignment.version nor movement is a Site version.
        var station = source.currentStation(resource, active.siteId());
        require(station != null && active.siteId().equals(station.id()));
        view.requireCurrent(resource);
        source.requireCurrent(resource, release);
        // The Orders view expires here. Orders independently retains its history and attempt checks.
        source.beforeCommit(resource, () -> {
            requireCurrent(resource);
            source.requireCurrent(resource, release);
            require(locked.equals(source.lock(resource, release)));
            require(station.equals(source.currentStation(resource, active.siteId())));
            source.requireCurrent(resource, release);
            requireCurrent(resource);
        });
        return station;
    }

    private static void require(boolean ok) { if (!ok) throw unavailable(); }
    private static IllegalStateException unavailable() { return new IllegalStateException("HANDBACK_ASSIGNMENT_UNAVAILABLE"); }
}
