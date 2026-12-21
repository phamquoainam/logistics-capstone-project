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
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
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

    // V95.6 compares scanIds with ORDER BY uuid. Java UUID.compareTo uses signed longs.
    private static final Comparator<UUID> SCAN_ORDER = Comparator.comparing(UUID::toString);

    public sealed interface RetryEvidence permits Reattempt, PendingRetry {
        AttemptEvidence approval();
    }

    /** Only the admitted pending view may compare this pair with the original release. */
    public record PendingRetry(HandbackRequestReads.Undelivered attempts) implements RetryEvidence {
        @Override public AttemptEvidence approval() { return attempts.approval().orElseThrow(); }
        @Override public String toString() { return "PendingRetry[redacted]"; }
    }

    /** Supplied by the owner of the original physical release, only for a second attempt. */
    public record Reattempt(DeliveryReattemptLink link, StationDeliveryRelease.Load load,
                            StationDeliveryRelease.Result receipt) implements RetryEvidence {
        @Override public AttemptEvidence approval() { return link.approvalEvidence(); }
    }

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

    /** Private transaction only. A missing response or an empty history is not proof of an unused key. */
    public enum KeyState { VERIFIED_UNUSED, RECORDED, UNAVAILABLE }

    public interface ConfirmationStore extends History, CourierSource {
        /** Lock the actor and operation key before checking history, through commit. */
        KeyState lockKey(Target target, UUID key);
        /** Resolve persisted Station scans, delivery state and holders under the same lock. */
        Physical lockPhysical(Target target, List<UUID> scanIds);
        /** Persist one receipt and its movement atomically. Any error must roll back the whole caller transaction. */
        void record(Target target, UUID key, Committed courier, Physical observed);
    }

    /**
     * Within the existing admitted transaction. Publish only after commit. Replay never reads current custody
     * or reapplies a movement. No HTTP input, DB adapter or authority is provided by this operation.
     */
    public static StationHandback.Receipt confirm(StationReceivingScope scope, Target target, UUID key,
                                                 List<UUID> scanIds, ConfirmationStore store,
                                                 HandbackRequestReads requests, HandbackRequestReads.Access admission,
                                                 FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                                                 Object resource) {
        var selected = selection(scope, target, key, scanIds, store, resource);
        store.requireCurrent(resource, target, key);
        var prior = store.lockKey(target, key);
        store.requireCurrent(resource, target, key);
        if (prior == KeyState.RECORDED) return recover(scope, target, key, selected, store, resource);
        if (prior != KeyState.VERIFIED_UNUSED) throw unavailable();

        // Keep exactly the facts that passed the review. Never resolve a new set after releasing an Orders view.
        class Locked implements CourierSource {
            Committed courier;
            Physical actual;
            @Override public void requireCurrent(Object physical, Target expected) {
                store.requireCurrent(physical, expected);
            }
            @Override public Committed lockCurrent(Revision request, UUID confirmation) {
                if (courier != null) throw unavailable();
                courier = store.lockCurrent(request, confirmation);
                return courier;
            }
            Physical read() {
                if (actual != null) throw unavailable();
                actual = store.lockPhysical(target, selected);
                return actual;
            }
        }
        var locked = new Locked();
        if (check(scope, target, locked, requests, admission, orders, access, resource, locked::read) != Result.EXACT_SET
                || locked.courier == null || locked.actual == null
                || !selected.equals(locked.actual.scans().stream().map(Scan::id).sorted(SCAN_ORDER).toList())) throw unavailable();
        store.requireCurrent(resource, target);
        store.requireCurrent(resource, target, key);
        store.record(target, key, locked.courier, locked.actual);
        var saved = readOriginal(target, key, selected, store, resource);
        if (!locked.courier.equals(saved.courier())
                || !java.util.Set.copyOf(locked.actual.scans()).equals(java.util.Set.copyOf(saved.scans()))
                || !saved.receipt().confirmedAt().equals(locked.actual.observedAt())) throw unavailable();
        return saved.receipt();
    }

    /**
     * Recover the original result under current confirmation authority. There is no fallback to
     * a new submission, a live Courier holder or the latest delivery assignment on this path.
     */
    public static StationHandback.Receipt recover(StationReceivingScope scope, Target target, UUID key,
                                                 List<UUID> scanIds, History history, Object resource) {
        var selected = selection(scope, target, key, scanIds, history, resource);
        return readOriginal(target, key, selected, history, resource).receipt();
    }

    private static List<UUID> selection(StationReceivingScope scope, Target target, UUID key, List<UUID> scanIds,
                                        History history, Object resource) {
        if (scope == null || target == null || target.request() == null || target.confirmationId() == null
                || target.confirmationId().equals(new UUID(0, 0)) || key == null || key.equals(new UUID(0, 0))
                || history == null || resource == null || scanIds == null || scanIds.isEmpty()
                || scanIds.stream().anyMatch(id -> id == null || id.equals(new UUID(0, 0)))) throw unavailable();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, target.clerk(), target.station(),
                target.stationVersion());
        var selected = scanIds.stream().sorted(SCAN_ORDER).toList();
        if (selected.stream().distinct().count() != selected.size()) throw unavailable();
        return selected;
    }

    private static Archived readOriginal(Target target, UUID key, List<UUID> selected, History history, Object resource) {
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
                || !selected.equals(row.scans().stream().map(Scan::id).sorted(SCAN_ORDER).toList())
                || !sameSelection(row.designated(), original.request())) throw unavailable();
        history.requireCurrent(resource, target, key);
        return row;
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

    /** Use persisted scan times and the same transaction_timestamp() as the V95.6 receipt. */
    public record Physical(List<Current> held, List<Scan> scans, Map<Binding, ? extends RetryEvidence> retries, Instant observedAt) {
        public Physical {
            held = List.copyOf(held);
            scans = List.copyOf(scans);
            retries = Map.copyOf(retries);
        }
    }

    /** A successful preflight is still only a candidate. No scan, receipt or movement is written here. */
    public static Result inspectScan(StationReceivingScope scope, Target target, CourierSource source,
                                     HandbackRequestReads requests, HandbackRequestReads.Access admission,
                                     FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                                     Object resource, Supplier<Physical> physical, Binding expected, String label) {
        if (expected == null || label == null || label.isBlank()) return Result.UNAVAILABLE;
        return review(scope, target, source, requests, admission, orders, access, resource, physical, expected, label);
    }

    public static Result check(StationReceivingScope scope, Target target, CourierSource source,
                               HandbackRequestReads requests, HandbackRequestReads.Access admission,
                               FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                               Object resource, Supplier<Physical> physical) {
        return review(scope, target, source, requests, admission, orders, access, resource, physical, null, null);
    }

    private static Result review(StationReceivingScope scope, Target target, CourierSource source,
                                 HandbackRequestReads requests, HandbackRequestReads.Access admission,
                                 FailedDeliveryReads orders, FailedDeliveryReads.Access access,
                                 Object resource, Supplier<Physical> physical, Binding expected, String label) {
        if (scope == null || target == null || target.request() == null || source == null
                || target.confirmationId() == null || target.confirmationId().equals(new UUID(0, 0))
                || requests == null || admission == null || orders == null || access == null || resource == null || physical == null)
            return Result.UNAVAILABLE;
        var station = target.station();
        var clerk = target.clerk();
        scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, clerk, station, target.stationVersion());
        admission.requireCurrent(resource, target.request());
        // Orders may recheck this access until projection exit. Keep the original issuer's denial
        // authoritative and bind any label comparison to this one Station operation and transaction.
        var stationAccess = new HandbackRequestReads.Access() {
            private final Thread issuer = Thread.currentThread();
            @Override public void requireCurrent(Object actual, Revision request) {
                if (Thread.currentThread() != issuer || actual != resource || !target.request().equals(request))
                    throw new SecurityException("HANDBACK_STATION_REQUIRED");
                scope.require(StationReceivingScope.Operation.HANDBACK_CONFIRM, clerk, station, target.stationVersion());
                admission.requireCurrent(actual, request);
            }
            @Override public void requireDesignation(Object actual, HandbackRequestReads.Designation selected) {
                requireCurrent(actual, target.request());
                admission.requireDesignation(actual, selected);
            }
            @Override public void requireStationScan(Object actual, HandbackRequestReads.Designation selected) {
                requireDesignation(actual, selected);
                if (!target.request().equals(selected.request()) || !station.equals(selected.station().id())
                        || target.stationVersion() != selected.station().version())
                    throw new SecurityException("HANDBACK_STATION_REQUIRED");
                admission.requireStationScan(actual, selected);
                source.requireCurrent(actual, target);
            }
        };
        var result = requests.read(stationAccess, target.request(), view -> {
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
                else comparison = compareLocked(target, current, source, orders, access, resource, physical,
                        expected, label, view, stationAccess);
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
                                        Object resource, Supplier<Physical> physical, Binding expected,
                                        String label, HandbackRequestReads.View labels, HandbackRequestReads.Access admission) {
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
            // Current validates the single first failure, approval v3 and successor v1.
            // Orders still indexes that failure by the original release. Custody uses the successor.
            if (designated.expired().isPresent()) {
                var proof = labels.requireExpiredSuccessor(resource, selection.items().getFirst());
                if (!designated.expired().get().equals(proof)
                        || Duration.between(retained.failedAt(), confirmation.confirmedAt())
                                .compareTo(DeliveryReattemptLink.WINDOW) < 0) return Result.UNAVAILABLE;
            } else if (!matches(item, release, retained, confirmation)) return Result.UNAVAILABLE;
            var failedRelease = retained.failure().release();
            access.requireCurrent(resource, failedRelease);
            var verified = orders.read(access, failedRelease, view -> {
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
            var evidence = designated.evidence().get(release.binding());
            access.requireCurrent(resource, evidence.failure().release());
            if (evidence.failure().confirmedAttempts() == 2) {
                retries++;
                if (!matchesRetry(item, evidence, observed.retries().get(release.binding())))
                    return Result.DELIVERY_CONFLICT;
            }
        }
        if (observed.retries().size() != retries) return Result.DELIVERY_CONFLICT;
        var comparison = expected == null
                ? StationHandback.compare(station, clerk, request, confirmation,
                        observed.held(), observed.scans(), observed.observedAt())
                : StationHandback.inspectNext(station, clerk, request, confirmation,
                        observed.held(), observed.scans(), observed.observedAt(), expected);
        source.requireCurrent(resource, target);
        if (comparison == Result.SCAN_CANDIDATE || comparison == Result.EXACT_SET) {
            labels.requireCurrent(resource);
            admission.requireStationScan(resource, selection);
            for (var scan : observed.scans())
                labels.requireRecordedStationScan(resource, scan.binding(), scan.labelSha256());
            if (comparison == Result.SCAN_CANDIDATE)
                labels.requireStationScan(resource, expected, label);
            admission.requireStationScan(resource, selection);
            source.requireCurrent(resource, target);
            labels.requireCurrent(resource);
        }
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

    private static boolean matchesRetry(Expected item, AttemptEvidence second, RetryEvidence supplied) {
        if (supplied instanceof PendingRetry pending) {
            var original = pending.approval().failure().release();
            return pending.attempts().current().equals(second)
                    && original.binding().equals(item.released().binding())
                    && original.movementId().equals(item.releaseMovementId())
                    && original.custodyVersion() == item.released().custodyVersion();
        }
        if (!(supplied instanceof Reattempt retry) || retry.link() == null) return false;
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
