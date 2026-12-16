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
import com.elogistic.backend.orders.api.HandbackRequestReads;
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
     * Lock the independently committed Courier confirmation inside the Orders designation read.
     * Verify non-COD from authoritative shipment facts, never from the existence of the request.
     * Retain private rechecks on this operation, resource and thread through commit.
     */
    public interface CourierSource {
        void requireCurrent(Object resource, Target target);
        Committed lockCurrent(Revision request, UUID confirmationId);
    }

    /** The exact Station and failure history revisions the Courier confirmed. */
    public record Committed(HandbackRequestReads.Designation original, boolean verifiedNonCod,
                            Confirmation confirmed) {}

    /** Independent, immutable Station and Courier observations retained at the original commit. */
    public record Archived(HandbackRequestReads.Designation designated, Committed courier,
                           List<Scan> scans, StationHandback.Receipt receipt) {
        public Archived { scans = List.copyOf(scans); }
        @Override public String toString() { return "ArchivedHandback[redacted]"; }
    }

    /** Resolve only this clerk's own confirmation on this connection. Retain private commit rechecks. */
    public interface History {
        void requireCurrent(Object resource, Target target, UUID key);
        Archived original(UUID key);
    }

    /**
     * Recover the original result under current confirmation authority. There is no fallback to
     * a new submission, a live Courier holder or the latest delivery assignment on this path.
     */
    public static StationHandback.Receipt recover(StationReceivingScope scope, Target target, UUID key,
                                                 List<UUID> scanIds, History history, Object resource) {
        if (scope == null || target == null || target.request() == null || target.confirmationId() == null
                || target.confirmationId().equals(new UUID(0, 0)) || key == null || key.equals(new UUID(0, 0))
                || history == null || resource == null || scanIds == null || scanIds.isEmpty()
                || scanIds.stream().anyMatch(java.util.Objects::isNull)) throw unavailable();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, target.clerk(), target.station(),
                target.stationVersion());
        var selected = scanIds.stream().sorted().toList();
        if (selected.stream().distinct().count() != selected.size()) throw unavailable();

        history.requireCurrent(resource, target, key);
        var row = history.original(key);
        history.requireCurrent(resource, target, key);
        if (row == null || row.designated() == null || row.courier() == null || !row.courier().verifiedNonCod()
                || !row.designated().equals(row.courier().original()) || row.courier().confirmed() == null)
            throw unavailable();
        var original = row.courier().confirmed();
        if (!target.confirmationId().equals(original.id()) || !target.request().equals(row.designated().request())
                || !target.station().equals(row.designated().station().id())
                || target.stationVersion() != row.designated().station().version()
                || !StationHandback.matchesReceipt(target.station(), target.clerk(), key, original, row.scans(), row.receipt())
                || !selected.equals(row.scans().stream().map(Scan::id).sorted().toList())
                || !sameSelection(row.designated(), original.request())) throw unavailable();
        history.requireCurrent(resource, target, key);
        return row.receipt();
    }

    // Both owners canonicalize by parcel ID. Compare the release and failed attempt, not just set size.
    private static boolean sameSelection(HandbackRequestReads.Designation designated, Request request) {
        if (!designated.request().equals(new Revision(request.id(), request.version()))
                || !designated.shipmentId().equals(request.shipmentId())
                || !designated.courierId().equals(request.courierId())
                || designated.items().size() != request.items().size()) return false;
        for (int i = 0; i < request.items().size(); i++) {
            var item = request.items().get(i);
            var expected = designated.items().get(i);
            if (!expected.release().equals(releaseOf(item))
                    || !expected.attempt().equals(new Revision(item.failedAttemptId(), item.attemptRevision())))
                return false;
        }
        return true;
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("HANDBACK_RECEIPT_UNAVAILABLE");
    }

    /** Use persisted scan times and the database clock at the locked read, never handset time. */
    public record Physical(List<Current> held, List<Scan> scans, Map<Binding, Reattempt> retries, Instant observedAt) {
        public Physical {
            held = List.copyOf(held);
            scans = List.copyOf(scans);
            retries = Map.copyOf(retries);
        }
    }

    public static Result check(StationReceivingScope scope, Target target, CourierSource source,
                               HandbackRequestReads requests, HandbackRequestReads.Access admission,
                               FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                               Object resource, Supplier<Physical> physical) {
        if (scope == null || target == null || target.request() == null || source == null
                || target.confirmationId() == null || target.confirmationId().equals(new UUID(0, 0))
                || requests == null || admission == null || orders == null || access == null || resource == null || physical == null)
            return Result.UNAVAILABLE;
        var station = target.station();
        var clerk = target.clerk();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, clerk, station, target.stationVersion());
        admission.requireCurrent(resource, target.request());
        var result = requests.read(admission, target.request(), view -> {
            if (view == null) return Result.UNAVAILABLE;
            admission.requireCurrent(resource, target.request());
            view.requireCurrent(resource);
            var observed = view.result();
            Result comparison = Result.UNAVAILABLE;
            if (observed instanceof HandbackRequestReads.Current current) {
                var designated = current.designation();
                admission.requireDesignation(resource, designated);
                if (!target.request().equals(designated.request())) comparison = Result.STALE_CONFIRMATION;
                else if (!station.equals(designated.station().id())) comparison = Result.WRONG_STATION;
                else if (target.stationVersion() != designated.station().version()) comparison = Result.STALE_CONFIRMATION;
                else comparison = compareLocked(target, current, source, orders, access, resource, physical);
                admission.requireDesignation(resource, designated);
            }
            view.requireCurrent(resource);
            return comparison;
        });
        admission.requireCurrent(resource, target.request());
        return result == null ? Result.UNAVAILABLE : result;
    }

    private static Result compareLocked(Target target, HandbackRequestReads.Current designated, CourierSource source,
                                        FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                                        Object resource, Supplier<Physical> physical) {
        var station = target.station();
        var clerk = target.clerk();
        source.requireCurrent(resource, target);
        var committed = source.lockCurrent(target.request(), target.confirmationId());
        source.requireCurrent(resource, target);
        if (committed == null || !committed.verifiedNonCod() || committed.confirmed() == null
                || committed.confirmed().confirmedAt() == null || committed.confirmed().request() == null)
            return Result.UNAVAILABLE;
        var selection = designated.designation();
        if (!selection.equals(committed.original())) return Result.STALE_CONFIRMATION;
        var confirmation = committed.confirmed();
        var request = confirmation.request();
        if (!target.request().equals(new Revision(request.id(), request.version()))
                || !target.confirmationId().equals(confirmation.id())) return Result.STALE_CONFIRMATION;
        if (!request.stationId().equals(station)) return Result.WRONG_STATION;
        if (!selection.shipmentId().equals(request.shipmentId()) || !selection.courierId().equals(request.courierId())
                || !request.courierId().equals(confirmation.courierId())
                || clerk == null || clerk.equals(new UUID(0, 0)) || clerk.equals(request.courierId())) return Result.STALE_CONFIRMATION;
        if (!sameSelection(selection, request)) return Result.UNAVAILABLE;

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
