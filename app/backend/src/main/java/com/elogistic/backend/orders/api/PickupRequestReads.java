package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Current Orders evidence for a single, explicitly booked non-COD Pickup.
 * No admission, assignment, collection, custody or disclosure authority.
 */
public interface PickupRequestReads {
    record Ref(UUID id, long version) {
        public Ref {
            requireId(id);
            if (version < 1) throw new IllegalArgumentException("PICKUP_VERSION_REQUIRED");
        }
    }

    /** V20 draft/version or V26 preparation/expected_version, never the post-BOOK version. */
    record Booking(Ref preparation, UUID quoteId, UUID shipmentId) {
        public Booking {
            Objects.requireNonNull(preparation);
            requireId(quoteId);
            requireId(shipmentId);
        }
    }

    record Slot(Ref ref, Instant start, Instant end, ZoneId zone) {
        public Slot {
            Objects.requireNonNull(ref);
            Objects.requireNonNull(zone);
            if (!start.isBefore(end)) throw new IllegalArgumentException("PICKUP_SLOT_INVALID");
        }
    }

    /**
     * Request revision also identifies the frozen pickup point inside Orders.
     * No contact details, address, operation key, label or price in this shared snapshot.
     * Coverage and Station are the versioned decision for this revision. A later
     * assignment requires the current Coverage, Site and availability checks again.
     */
    record Snapshot(Ref request, Booking booking, Ref coverage, Ref station, Slot slot, List<Binding> parcels) {
        public Snapshot {
            Objects.requireNonNull(request);
            Objects.requireNonNull(booking);
            Objects.requireNonNull(coverage);
            Objects.requireNonNull(station);
            Objects.requireNonNull(slot);
            parcels = exactSet(booking.shipmentId(), parcels);
        }

        /** Compare independently loaded confirmed receipt and full Shipment, never a scan or a page. */
        private void requireBookedLoad(Booking receipt, List<Binding> booked) {
            if (!booking.equals(receipt) || !parcels.equals(exactSet(booking.shipmentId(), booked)))
                throw new IllegalArgumentException("PICKUP_BOOKING_MISMATCH");
        }
    }

    private static List<Binding> exactSet(UUID shipmentId, List<Binding> input) {
        var copy = List.copyOf(input);
        if (copy.isEmpty()) throw new IllegalArgumentException("PICKUP_EMPTY_LOAD");
        var seen = new HashSet<UUID>();
        for (Binding parcel : copy) {
            requireId(parcel.parcelId());
            if (!shipmentId.equals(parcel.shipmentId()) || !seen.add(parcel.parcelId()))
                throw new IllegalArgumentException("PICKUP_PARCEL_MISMATCH");
        }
        return copy.stream().sorted(Comparator.comparing(Binding::parcelId)).toList();
    }

    private static void requireId(UUID id) {
        if (id == null || id.equals(new UUID(0, 0))) throw new IllegalArgumentException("PICKUP_ID_REQUIRED");
    }

    sealed interface Result permits Current, Cancelled, Unavailable {}
    /** A verified non-cancelled request says nothing about the presence or absence of an assignment. */
    final class Current implements Result {
        private final Snapshot snapshot;

        public Current(Snapshot snapshot, Booking receipt, List<Binding> booked) {
            this.snapshot = Objects.requireNonNull(snapshot);
            snapshot.requireBookedLoad(receipt, booked);
        }

        public Snapshot snapshot() { return snapshot; }
    }
    record Cancelled(Ref request) implements Result {
        public Cancelled { Objects.requireNonNull(request); }
    }
    enum Unavailable implements Result { SOURCE_UNAVAILABLE, INCOMPLETE, STALE, OUTSIDE_POLICY_SCOPE }

    /** Issued by Dispatch after admission for SITE_READ and PICKUP_ASSIGNMENT_READ
     * at this Station. The issuer retains private authority checks until commit. */
    @FunctionalInterface
    interface PoolAccess {
        void requireStation(Object resource, UUID stationId);
    }

    /** Position in the current Station listing, never a durable event checkpoint. */
    record PoolCursor(Instant recordedAt, UUID requestId) {
        public PoolCursor {
            requireId(requestId);
            if (recordedAt == null || recordedAt.getNano() % 1000 != 0
                    || recordedAt.isBefore(Instant.EPOCH) || !recordedAt.isBefore(Instant.parse("+10000-01-01T00:00:00Z")))
                throw new IllegalArgumentException("PICKUP_CURSOR_INVALID");
        }
    }

    record PoolCandidate(Ref request, Ref station, Slot slot, int parcelCount, String originAreaCode,
                         PoolCursor cursor) {
        public PoolCandidate {
            Objects.requireNonNull(station);
            Objects.requireNonNull(slot);
            if (!request.id().equals(cursor.requestId()) || parcelCount <= 0
                    || originAreaCode == null || originAreaCode.isBlank())
                throw new IllegalArgumentException("PICKUP_CANDIDATE_INVALID");
        }
    }
    record PoolBatch(List<PoolCandidate> items, boolean hasMore) {
        public PoolBatch { items = List.copyOf(items); }
    }

    /** Current non-cancelled candidates only, in (recordedAt,requestId) order. Pass
     * null for the first cursor and 1..25 for limit. Dispatch must verify history,
     * current eligibility and workload before paging its results. No assignment
     * authority. Never upgrade these shared locks into an assignment command. */
    default PoolBatch poolCandidates(PoolAccess access, UUID stationId, PoolCursor after, int limit) {
        throw new IllegalStateException("PICKUP_POOL_UNAVAILABLE");
    }

    /** Search one exact request within the authorized Station, independently of page.
     * A legacy implementation must never substitute the first page for an exact match. */
    default PoolBatch poolCandidates(PoolAccess access, UUID stationId, PoolCursor after, int limit, UUID requestId) {
        if (requestId == null) return poolCandidates(access, stationId, after, limit);
        if (after != null || requestId.equals(new UUID(0, 0)))
            throw new IllegalArgumentException("PICKUP_POOL_INVALID");
        throw new IllegalStateException("PICKUP_POOL_UNAVAILABLE");
    }

    /** Only the immutable slot selected by this exact assigned revision. */
    record AssignedSlot(Ref request, Slot slot) {
        public AssignedSlot {
            Objects.requireNonNull(request);
            Objects.requireNonNull(slot);
        }
    }

    /** Dispatch holds the Courier capacity lock and verifies the ENTIRE committed
     * assignment set for this Courier and Station, including an empty set.
     * Retain private IAM and assignment checks until transaction completion. */
    @FunctionalInterface
    interface AssignedLoadAccess {
        void requireComplete(Object resource, UUID courierId, UUID stationId, List<Ref> requests);
    }

    /** Internal workload input only. No availability, assignment or disclosure authority.
     * Preserve input order and fail as a unit on missing, stale, duplicate or foreign requests. */
    default List<AssignedSlot> assignedSlots(AssignedLoadAccess access, UUID courierId, UUID stationId,
                                             List<Ref> requests) {
        throw new IllegalStateException("PICKUP_LOAD_UNAVAILABLE");
    }

    enum Purpose { ASSIGNMENT, COLLECTION, RECEIVING, COURIER_DETAIL }

    /** Dispatcher pool only. No street, contacts, actor or commercial data. */
    record PoolArea(String locality, String administrativeArea) {
        public PoolArea {
            PickupAddress.validate(locality, 160);
            PickupAddress.validate(administrativeArea, 160);
        }
        @Override public String toString() { return "PoolArea[redacted]"; }
    }

    /**
     * Dispatch-issued proof for this exact request and Station, under ASSIGNMENT.
     * Require SITE_READ + PICKUP_ASSIGNMENT_READ, verified BOOK history, open
     * and never assigned. Retain private IAM and history checks through commit.
     */
    interface PoolAreaAccess extends Access {
        void requireOpenUnassigned(Object resource, Snapshot locked);
    }

    /** Separate from poolCandidates and Courier detail. No-store, never journal or log. */
    default PoolArea currentPoolArea(PoolAreaAccess access, Ref request) {
        throw new IllegalStateException("PICKUP_POOL_AREA_UNAVAILABLE");
    }

    /** Dedicated detail GET only. Never serialize this in commands, receipts, events or journals. */
    record PickupAddress(String addressLine, String locality, String administrativeArea) {
        public PickupAddress {
            validate(addressLine, 500);
            validate(locality, 160);
            validate(administrativeArea, 160);
        }
        private static void validate(String value, int limit) {
            if (value == null || value.isBlank() || !value.equals(value.strip())
                    || value.codePointCount(0, value.length()) > limit
                    || value.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalStateException("PICKUP_ADDRESS_UNAVAILABLE");
        }
        @Override public String toString() { return "PickupAddress[redacted]"; }
    }

    /**
     * Dispatch-issued proof for the assigned Courier summary and detail only. Require current Native session, SITE_READ and
     * PICKUP_TASK_READ at this Station. Lock and verify the exact current assignment,
     * its Courier, request and full load. Deny after COLLECT or FAIL. The issuer retains
     * its private assignment and authority checks through transaction completion.
     */
    interface CourierDetailAccess extends Access {
        void requireOpenAssignment(Object resource, Ref assignment, Snapshot locked);
    }

    /** Same open-assignment proof as detail. Map to list metadata only, never serialize Snapshot. */
    default <T> T currentForCourierSummary(CourierDetailAccess access, Ref request, Ref assignment,
                                          Function<Snapshot, T> projection) {
        throw new IllegalStateException("PICKUP_REQUEST_UNAVAILABLE");
    }

    /** No address for listing, scans, command recovery, Station or Dispatcher. */
    default <T> T currentForCourierDetail(CourierDetailAccess access, Ref request, Ref assignment,
                                         BiFunction<Snapshot, PickupAddress, T> projection) {
        throw new IllegalStateException("PICKUP_ADDRESS_UNAVAILABLE");
    }

    /**
     * Issued by the owning workflow for this action, exact request and admitted Station.
     * Recheck real actor, tenant/site, operation scope and transaction. Deny foreign
     * requests before disclosing state, including cancellation. IDs alone are not proof.
     */
    interface Access {
        void requireCurrent(Object resource, Purpose purpose, Ref request, UUID stationId);
    }

    /** Internal input for current Coverage checks. Never a client route or a scheduling decision. */
    record BookedRoute(Booking booking, String datasetVersion, String serviceCode,
                       String originAreaCode, String destinationAreaCode) {
        public BookedRoute {
            Objects.requireNonNull(booking);
            code(datasetVersion, 64);
            code(serviceCode, 32);
            code(originAreaCode, 32);
            code(destinationAreaCode, 32);
        }
        private static void code(String value, int limit) {
            if (value == null || value.length() > limit || !value.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))
                throw new IllegalStateException("PICKUP_ROUTE_UNAVAILABLE");
        }
        @Override public String toString() { return "BookedRoute[redacted]"; }
    }

    interface View {
        /** Assignment/collection only, inside the locked current request. No receipt replay depends on this. */
        default BookedRoute bookedRoute(Object resource) {
            throw new IllegalStateException("PICKUP_ROUTE_UNAVAILABLE");
        }

        Result result();
        void requireCurrent(Object resource);

        /**
         * Inside currentForAssignment or authorized currentForCollection only, resolve
         * immutable revision 1 for Dispatch's
         * history anchor. The selected revision in result() remains the sole current
         * request. A historic slot cannot authorize assignment or collection.
         */
        default Current originalBooking(Object resource) {
            throw new IllegalStateException("PICKUP_BOOKING_UNAVAILABLE");
        }

        /**
         * Current assigned Courier collection only. Verify a single actual scan against
         * a member of the confirmed load before custody. No lookup, label disclosure,
         * deduplication, completion or transfer. Dispatch verifies the full scan set.
         */
        default void requireCollectionScan(Object resource, Binding expected, String barcode) {
            throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        }

        /**
         * Recheck an existing Courier scan only in currentForCollection. Dispatch supplies
         * the persisted lowercase SHA-256 hex of the exact UTF-8 barcode and verifies
         * provenance, actor, timing and completeness independently. Never admits a new scan.
         */
        default void requireRecordedCollectionScan(Object resource, Binding expected, String labelSha256) {
            throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        }

        /** Same digest contract for a separate Station scan, only in currentForReceiving. */
        default void requireRecordedReceivingScan(Object resource, Binding expected, String labelSha256) {
            throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        }

        /**
         * Verify one raw Station scan inside currentForReceiving, before Station custody.
         * Dispatch still verifies the assigned Courier, committed collection proof,
         * current holder, scan timing and exact set. This check cannot transfer custody.
         */
        default void requireReceivingScan(Object resource, Binding expected, String barcode) {
            throw new IllegalStateException("PICKUP_SCAN_UNAVAILABLE");
        }
    }

    /**
     * All reads lock the request against cancel, reschedule and assignment in the
     * original transaction. Verify the current revision and independent receipt/load before
     * exposing Current. Recheck issued access and source around the projection,
     * expire the view on exit, retain private checks and locks through commit.
     * Missing, stale or incompatible facts never imply an assignable request.
     * Dispatcher must also verify the unexpired slot and explicit absence of assignment.
     */
    <T> T currentForAssignment(Access access, Ref request, Function<View, T> projection);

    /** Same checks. Dispatch must bind the current assigned Courier and version before collection. */
    <T> T currentForCollection(Access access, Ref request, Function<View, T> projection);

    /**
     * Same transaction and completeness contract. Receiving must additionally match
     * committed proof, assignment, current Courier custody and actual Station scans.
     * The end of a scheduling slot cannot invalidate a committed collection.
     */
    <T> T currentForReceiving(Access access, Ref request, Function<View, T> projection);
}
