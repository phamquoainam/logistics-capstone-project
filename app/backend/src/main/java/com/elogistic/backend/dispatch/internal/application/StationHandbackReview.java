package com.elogistic.backend.dispatch.internal.application;

import com.elogistic.backend.dispatch.api.DeliveryReattemptLink;
import com.elogistic.backend.dispatch.api.StationDeliveryRelease;
import com.elogistic.backend.dispatch.internal.domain.StationHandback;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Confirmation;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Current;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Expected;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Request;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Result;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.FailedDeliveryReads;
import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * BC-077. Run only within the Station's issued confirmation scope for a current
 * handback request. No decision about whether to request handback is made here.
 */
public final class StationHandbackReview {
    private StationHandbackReview() {}

    /** Supplied by the owner of the original physical release, only for a second attempt. */
    public record Reattempt(DeliveryReattemptLink link, StationDeliveryRelease.Load load,
                            StationDeliveryRelease.Result receipt) {}

    /** Original selection only. It supplies no evidence, assignment, authorization or possession. */
    public record Target(UUID station, long stationVersion, UUID clerk, Revision request, UUID confirmationId) {}

    /**
     * Issued within the Station confirmation transaction. Check the same physical resource, thread,
     * active actor, Station and operation before disclosing the request. Lock the current designation
     * and the committed Courier confirmation before Orders. The owner retains its lock and private
     * checks through commit. Never infer a request from a failure, an assignment or a release.
     */
    public interface DesignationSource {
        void requireCurrent(Object resource, Target target);
        Designation lockCurrent(Revision request, UUID confirmationId);
    }

    /** Server-only current designation, retained failure evidence and independently committed confirmation. */
    public record Designation(Request request, boolean verifiedNonCod, Map<Binding, AttemptEvidence> evidence,
                              Confirmation confirmed) {
        public Designation { evidence = Map.copyOf(evidence); }
    }

    /** Use persisted scan times and the database clock at the locked read, never handset time. */
    public record Physical(List<Current> held, List<Scan> scans, Map<Binding, Reattempt> retries, Instant observedAt) {
        public Physical {
            held = List.copyOf(held);
            scans = List.copyOf(scans);
            retries = Map.copyOf(retries);
        }
    }

    public static Result check(StationReceivingScope scope, Target target, DesignationSource source,
                               FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                               Object resource, Supplier<Physical> physical) {
        if (scope == null || target == null || target.request() == null || source == null
                || target.confirmationId() == null || target.confirmationId().equals(new UUID(0, 0))
                || orders == null || access == null || resource == null || physical == null)
            return Result.UNAVAILABLE;
        var station = target.station();
        var clerk = target.clerk();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, clerk, station, target.stationVersion());
        source.requireCurrent(resource, target);
        var designated = source.lockCurrent(target.request(), target.confirmationId());
        source.requireCurrent(resource, target);
        if (designated == null || !designated.verifiedNonCod() || designated.request() == null
                || designated.confirmed() == null || designated.confirmed().confirmedAt() == null)
            return Result.UNAVAILABLE;
        var request = designated.request();
        var confirmation = designated.confirmed();
        if (!target.request().equals(new Revision(request.id(), request.version()))
                || !target.confirmationId().equals(confirmation.id())) return Result.STALE_CONFIRMATION;
        if (!request.stationId().equals(station)) return Result.WRONG_STATION;
        if (!request.equals(confirmation.request()) || !request.courierId().equals(confirmation.courierId())
                || clerk == null || clerk.equals(new UUID(0, 0)) || clerk.equals(request.courierId())) return Result.STALE_CONFIRMATION;
        if (request.items().size() != designated.evidence().size()) return Result.UNAVAILABLE;

        // Request sorts by parcel. Orders retains private checks through commit, even after each view expires.
        for (var item : request.items()) {
            var release = releaseOf(item);
            var retained = designated.evidence().get(release.binding());
            if (!matches(item, release, retained, confirmation)) return Result.UNAVAILABLE;
            access.requireCurrent(resource, release);
            var verified = orders.read(access, release, view -> {
                if (view == null) return false;
                view.requireCurrent(resource);
                boolean current = retained.failure().equals(view.result())
                        && view.evidence().filter(retained::equals).isPresent();
                view.requireCurrent(resource);
                return current;
            });
            if (!Boolean.TRUE.equals(verified)) return Result.UNAVAILABLE;
        }

        source.requireCurrent(resource, target);
        var observed = physical.get();
        source.requireCurrent(resource, target);
        if (observed == null) return Result.UNAVAILABLE;
        int retries = 0;
        for (var item : request.items()) {
            var release = releaseOf(item);
            access.requireCurrent(resource, release);
            var evidence = designated.evidence().get(release.binding());
            if (evidence.failure().confirmedAttempts() == 2) {
                retries++;
                if (!matchesRetry(item, evidence, observed.retries().get(release.binding())))
                    return Result.DELIVERY_CONFLICT;
            }
        }
        if (observed.retries().size() != retries) return Result.DELIVERY_CONFLICT;
        var comparison = StationHandback.compare(station, clerk, request, confirmation,
                observed.held(), observed.scans(), observed.observedAt());
        source.requireCurrent(resource, target);
        return comparison;
    }

    private static Release releaseOf(Expected item) {
        var assigned = item.assignment();
        return new Release(item.released().binding(), new Revision(assigned.id(), assigned.version()),
                assigned.courierId(), item.releaseMovementId(), item.released().custodyVersion());
    }

    private static boolean matches(Expected item, Release release, AttemptEvidence evidence, Confirmation confirmation) {
        if (evidence == null || evidence.failedAt().isAfter(confirmation.confirmedAt())) return false;
        var failed = evidence.failure();
        return failed.release().equals(release)
                && failed.attempt().equals(new Revision(item.failedAttemptId(), item.attemptRevision()))
                && failed.source().policy().equals(DeliveryReattemptLink.POLICY)
                && failed.source().maxAttempts() == DeliveryReattemptLink.MAX_ATTEMPTS
                && failed.disposition() instanceof FailedDeliveryReads.NoDecision;
    }

    private static boolean matchesRetry(Expected item, AttemptEvidence second, Reattempt retry) {
        if (retry == null || retry.link() == null) return false;
        var link = retry.link();
        var first = link.approvalEvidence().failure();
        var original = first.release();
        // The live second failure has superseded the first approval. Check its history,
        // not the command guard for an attempt that has not yet taken place.
        return link.next().equals(item.assignment()) && !link.assignedAt().isAfter(second.failedAt())
                && !first.attempt().id().equals(item.failedAttemptId())
                && original.binding().equals(item.released().binding())
                && original.movementId().equals(item.releaseMovementId())
                && original.custodyVersion() == item.released().custodyVersion()
                && link.matchesHistory(retry.load(), retry.receipt());
    }
}
