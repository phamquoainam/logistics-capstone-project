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

    /** Immutable evidence retained at designation. Never populated from Station or Courier input. */
    public record Designation(Request request, boolean verifiedNonCod, Map<Binding, AttemptEvidence> evidence) {
        public Designation { evidence = Map.copyOf(evidence); }
    }

    public record Physical(List<Current> held, List<Scan> scans, Map<Binding, Reattempt> retries) {
        public Physical {
            held = List.copyOf(held);
            scans = List.copyOf(scans);
            retries = Map.copyOf(retries);
        }
    }

    public static Result check(String environment, UUID station, UUID clerk, Designation designated,
                               Confirmation confirmation, FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                               Object resource, Supplier<Physical> physical) {
        if (!("LOCAL".equals(environment) || "TEST".equals(environment))
                || designated == null || !designated.verifiedNonCod() || designated.request() == null
                || confirmation == null || confirmation.id() == null || confirmation.id().equals(new UUID(0, 0))
                || confirmation.confirmedAt() == null
                || orders == null || access == null || resource == null || physical == null)
            return Result.UNAVAILABLE;
        var request = designated.request();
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

        var observed = physical.get();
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
        return StationHandback.compare(station, clerk, request, confirmation, observed.held(), observed.scans());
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
