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
import java.util.UUID;
import java.util.function.Function;

/**
 * Orders designation for BC-077. Only a persisted, current handback request in the
 * approved non-COD cohort can produce Current. No assignment, review outcome,
 * failure history, scan or client selection can establish a designation.
 */
public interface HandbackRequestReads {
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

    /** Internal evidence only. Consumers still recheck FailedDeliveryReads under the same locks. */
    record Current(Designation designation, Map<Binding, AttemptEvidence> evidence) implements Result {
        public Current {
            evidence = Map.copyOf(evidence);
            if (evidence.size() != designation.items().size()) throw new IllegalArgumentException("INCOMPLETE_HANDBACK");
            for (var item : designation.items()) {
                var proof = evidence.get(item.release().binding());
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

    interface View {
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
