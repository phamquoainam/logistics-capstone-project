package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.FailedDeliveryReads.AttemptEvidence;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Release;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Orders designation for BC-077. Only a persisted, current handback request in the
 * approved non-COD cohort can produce Current. No assignment, review outcome,
 * failure history, scan or client selection can establish a designation.
 */
public interface HandbackRequestReads {
    /** Server-side command input and original-key recovery. The issuer retains the current
     * Courier, held non-COD Release and operation permission; no client supplies history. */
    interface Requests {
        FailedDeliveryCommands.Expected input(FailedDeliveryReads.Access access,Release release,UUID key);
        Optional<Designation> receipt(FailedDeliveryReads.Access access,Release release,UUID key);
    }
    /** Effective assignment for this failure, original physical movement and custody version. */
    record Item(Release release, Revision attempt, Revision history) {
        public Item {
            Objects.requireNonNull(release);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(history);
        }
    }

    /** The complete designated subset of one Shipment, independent of the Courier confirmation. */
    record Designation(Revision request, Revision station, UUID shipmentId, UUID courierId, List<Item> items) {
        public Designation {
            Objects.requireNonNull(request);
            Objects.requireNonNull(station);
            items = List.copyOf(items);
            if (items.isEmpty()) throw new IllegalArgumentException("EMPTY_HANDBACK");
            var parcels = new HashSet<UUID>();
            var attempts = new HashSet<UUID>();
            for (var item : items) {
                var release = item.release();
                if (!release.binding().shipmentId().equals(shipmentId) || !release.courierId().equals(courierId)
                        || !parcels.add(release.binding().parcelId()) || !attempts.add(item.attempt().id()))
                    throw new IllegalArgumentException("INVALID_HANDBACK_SET");
            }
            items = items.stream().sorted(Comparator.comparing(i -> i.release().binding().parcelId())).toList();
        }
        @Override public String toString() { return "HandbackDesignation[redacted]"; }
    }

    sealed interface Result permits Current, Unavailable {}

    /** A single failure (history 2), its retained approval (history 3) and the physical holder's
     * successor assignment. Never synthesize a failure for that assignment. */
    record ExpiredSuccessor(Item original, Revision approval, Item effective) {
        public ExpiredSuccessor {
            var first=original.release();
            var next=effective.release();
            if(original.history().version()!=2 || approval.version()!=3 || effective.history().version()!=3
                    || !original.history().id().equals(effective.history().id())
                    || original.attempt().version()!=1 || !original.attempt().equals(effective.attempt())
                    || next.assignment().version()!=1 || first.assignment().id().equals(next.assignment().id())
                    || !first.binding().equals(next.binding()) || !first.courierId().equals(next.courierId())
                    || !first.movementId().equals(next.movementId()) || first.custodyVersion()!=next.custodyVersion())
                throw new IllegalArgumentException("INVALID_EXPIRED_SUCCESSOR");
        }

        private boolean matches(AttemptEvidence evidence) {
            var first=evidence.failure();
            return first.confirmedAttempts()==1 && first.source().maxAttempts()==2
                    && first.source().policy().equals(new DeliveryRestrictionReads.Policy("CUR-07","2026-12-15"))
                    && first.release().equals(original.release()) && first.attempt().equals(original.attempt())
                    && first.source().history().equals(effective.history())
                    && first.disposition() instanceof FailedDeliveryReads.Decision d
                    && d.kind()==FailedDeliveryReads.Kind.REATTEMPT_APPROVED && d.reference().equals(approval)
                    && (evidence.reason()==FailedDeliveryReads.Reason.RECIPIENT_ABSENT
                        || evidence.reason()==FailedDeliveryReads.Reason.RECIPIENT_RESCHEDULED);
        }
        @Override public String toString(){return "ExpiredSuccessor[redacted]";}
    }

    /** Internal evidence only. Consumers still recheck FailedDeliveryReads under the same locks. */
    record Current(Designation designation, Map<Binding, AttemptEvidence> evidence,
                   Optional<ExpiredSuccessor> expired) implements Result {
        public Current(Designation designation,Map<Binding,AttemptEvidence> evidence) {
            this(designation,evidence,Optional.empty());
        }
        public Current {
            evidence = Map.copyOf(evidence);
            if (evidence.size() != designation.items().size()) throw new IllegalArgumentException("INCOMPLETE_HANDBACK");
            for (var item : designation.items()) {
                var proof = evidence.get(item.release().binding());
                if(expired.isPresent()){
                    if(proof==null || designation.items().size()!=1 || !item.equals(expired.get().effective())
                            || !expired.get().matches(proof))throw new IllegalArgumentException("EXPIRED_SUCCESSOR_MISMATCH");
                    continue;
                }
                if (proof == null || !(proof.failure().disposition() instanceof FailedDeliveryReads.NoDecision)
                        || !item.release().equals(proof.failure().release())
                        || !item.attempt().equals(proof.failure().attempt())
                        || !item.history().equals(proof.failure().source().history()))
                    throw new IllegalArgumentException("MISMATCHED_HANDBACK_EVIDENCE");
            }
        }
        @Override public String toString() { return "CurrentHandback[redacted]"; }
    }

    record Unavailable(DeliveryRestrictionReads.UnavailableReason reason) implements Result {
        public Unavailable { Objects.requireNonNull(reason); }
    }

    /**
     * Internal recovery of an existing Courier confirmation only. The issuing workflow
     * binds the V95 receipt, original key, actor, exact Station and non-COD scope to
     * this transaction and retains private authorization checks until commit.
     */
    interface ReceiptAccess {
        void requireRecorded(Object resource, UUID operationKey, Designation expected);
    }

    interface History {
        /** Match independently persisted V93 facts. Never a Current, scan or write proof. */
        Designation original(ReceiptAccess access, UUID operationKey, Designation expected);
    }

    /** The workflow verifies this Courier session and exact recovery scope before disclosure
     * and after the callback. Its independent private checks last through commit. */
    interface CourierLookupAccess {
        void requireLookup(Object resource, Revision request, UUID stationId, UUID courierId, UUID operationKey);
    }

    /** Issuer checks the active Courier session, exact Station and read scope on this resource.
     * It retains independent private checks through commit. The callback is never retained by Orders. */
    interface CandidateAccess {
        void requireCurrent(Object resource, UUID stationId, UUID courierId);
    }

    /** Internal V93 references only, before filtering against Dispatch confirmation and Station receipt. */
    record CandidatePage(List<Revision> requests, Optional<Revision> nextAfter) {
        public CandidatePage {
            requests = List.copyOf(requests);
            Objects.requireNonNull(nextAfter);
            if (nextAfter.isPresent() && (requests.isEmpty() || !nextAfter.get().equals(requests.getLast())))
                throw new IllegalArgumentException("INVALID_HANDBACK_CURSOR");
        }
        @Override public String toString() { return "HandbackCandidates[redacted]"; }
    }

    interface CourierCandidates {
        /** Scan in PostgreSQL UUID order. Pass the previous nextAfter verbatim, or empty on refresh.
         * Revalidate each reference via read in this transaction, plus Assignment, custody and V95.
         * Never disclose raw candidates or use this page as action proof. Propagate source failures. */
        <T> T withCandidates(CandidateAccess access, UUID stationId, UUID courierId, Optional<Revision> after,
                             int limit, Function<CandidatePage,T> projection);
    }

    interface CourierRecovery {
        /** Resolve only the original server command. The callback must invoke the supplied History
         * under an independently recorded V95 receipt. Never use the projection for a new operation. */
        <T> T withOriginal(CourierLookupAccess access, Revision request, UUID stationId, UUID courierId,
                           UUID operationKey, BiFunction<Designation, History, T> recover);
    }

    /** Immutable V95 STATION_RECEIPT facts resolved by its owner, never from client input. */
    record StationRecord(Revision request, Revision station, UUID shipmentId, List<UUID> parcelIds) {
        public StationRecord {
            Objects.requireNonNull(request);
            Objects.requireNonNull(station);
            parcelIds = List.copyOf(parcelIds);
            var zero = new UUID(0, 0);
            if (shipmentId == null || zero.equals(shipmentId) || parcelIds.isEmpty()
                    || parcelIds.contains(zero) || new HashSet<>(parcelIds).size() != parcelIds.size())
                throw new IllegalArgumentException("INVALID_STATION_RECEIPT");
            parcelIds = parcelIds.stream().sorted().toList();
        }
        @Override public String toString() { return "StationRecord[redacted]"; }
    }

    /** Issuer checks the recorded clerk, original Station key, scope, permissions and receipt
     * on this resource. Retain private checks through commit, independently of this callback. */
    interface StationReceiptAccess {
        void requireRecorded(Object resource, UUID clerkKey, StationRecord receipt);
    }

    interface StationHistory {
        /** Recover V93 after physical receiving. Neither live custody nor permission to receive. */
        Designation originalStation(StationReceiptAccess access, UUID clerkKey, StationRecord receipt);
    }

    interface Access {
        /** Issued operation, identity, site and exact request scope on this transaction. */
        void requireCurrent(Object resource, Revision request);
        /** Verify Station version, Courier, scope and complete declared set before disclosure. */
        void requireDesignation(Object resource, Designation designation);
        /** Only a live Station receiving action under the designated Site may verify labels. */
        default void requireStationScan(Object resource, Designation designation) {
            throw new SecurityException("HANDBACK_STATION_REQUIRED");
        }
    }

    /**
     * Only valid inside the current request callback. Orders verified terminal NONE, no successful
     * attempt or accepted POD and the exact retained first approval where required. Dispatch must
     * still match its successor assignment, physical holder and original Operations release receipt.
     */
    record Undelivered(AttemptEvidence current, Optional<AttemptEvidence> approval) {
        public Undelivered {
            Objects.requireNonNull(current);
            Objects.requireNonNull(approval);
            var failed = current.failure();
            if (!(failed.disposition() instanceof FailedDeliveryReads.NoDecision)
                    || failed.source().maxAttempts() != 2
                    || (failed.confirmedAttempts() == 2) != approval.isPresent())
                throw new IllegalArgumentException("HANDBACK_ATTEMPT_MISMATCH");
            if (approval.isPresent()) {
                var initial = approval.get();
                var first = initial.failure();
                var original = first.release();
                var effective = failed.release();
                if (first.confirmedAttempts() != 1 || first.source().maxAttempts() != 2
                        || !(first.disposition() instanceof FailedDeliveryReads.Decision decision)
                        || decision.kind() != FailedDeliveryReads.Kind.REATTEMPT_APPROVED
                        || decision.reference().version() != first.source().history().version()
                        || !first.source().policy().equals(failed.source().policy())
                        || !first.source().history().id().equals(failed.source().history().id())
                        || first.source().history().version() != 3 || failed.source().history().version() != 5
                        || first.attempt().id().equals(failed.attempt().id())
                        || !original.binding().equals(effective.binding())
                        || !original.courierId().equals(effective.courierId())
                        || !original.movementId().equals(effective.movementId())
                        || original.custodyVersion() != effective.custodyVersion()
                        || original.assignment().id().equals(effective.assignment().id())
                        || initial.failedAt().isAfter(current.failedAt()))
                    throw new IllegalArgumentException("HANDBACK_APPROVAL_MISMATCH");
            }
        }
        @Override public String toString() { return "Undelivered[redacted]"; }
    }

    interface View {
        default ExpiredSuccessor requireExpiredSuccessor(Object resource,Item expected) {
            requireCurrent(resource);
            if(!(result() instanceof Current current) || current.expired().isEmpty()
                    || !current.expired().get().effective().equals(expected))
                throw new IllegalStateException("EXPIRED_SUCCESSOR_UNAVAILABLE");
            requireCurrent(resource);
            return current.expired().get();
        }
        /** No fallback to a missing receipt, a current failed attempt alone or a caller-supplied approval. */
        default Undelivered requireUndelivered(Object resource, Item expected) {
            throw new IllegalStateException("HANDBACK_PROOF_UNAVAILABLE");
        }
        Result result();
        void requireCurrent(Object resource);
        /** Match one original label. Does not record a scan, disclose a label or change custody. */
        default void requireStationScan(Object resource, Binding expected, String barcode) {
            throw new IllegalStateException("HANDBACK_SCAN_UNAVAILABLE");
        }
        /** Verify a persisted lower-case SHA-256 hex digest of the unmodified UTF-8 label. */
        default void requireRecordedStationScan(Object resource, Binding expected, String labelSha256) {
            throw new IllegalStateException("HANDBACK_SCAN_UNAVAILABLE");
        }
    }

    /**
     * Check access before lookup. Lock the exact current designation, verify cohort,
     * policy and retained evidence. Missing, stale or incompatible sources are unavailable.
     * Keep private rechecks through commit on the issuing thread and connection.
     * The public view expires on callback exit. No receipt, custody or write authority.
     */
    <T> T read(Access access, Revision request, Function<View, T> projection);
}
