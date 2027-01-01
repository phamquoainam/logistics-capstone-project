package com.elogistic.backend.merchant.api;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;

/** Minimal current coverage for the issued OPS transaction; not a routing decision or authority. */
public interface OperationsCoverageReads {
    @FunctionalInterface
    interface Access {
        /** Delegate to the live Dispatch Inventory View, retaining its Identity/Network locks. */
        void requireCurrent(Object physicalTransactionResource);
    }

    NetworkCoverageReads.Availability availability(Access access, String fromAreaCode,
                                                  String toAreaCode, String serviceCode);

    /** Source-bound half-open window; no View/authority escapes with these immutable facts.
     * A mutation must recheck these bounds against database time at native deferred completion. */
    record Validity(UUID coverageId, long publishedVersion, Instant effectiveFrom, Instant effectiveTo) {}
    record Resolution(NetworkCoverageReads.Availability availability, Validity validity) {}

    /** Immutable booking facts obtained from the owning Orders reader, not a
     * replacement route assembled from the current Hub's area or a request body. */
    record BookedService(String datasetVersion, String serviceCode,
                         String originAreaCode, String destinationAreaCode) {}

    /** Current publication of the whole booked customer service. Deliberately
     * contains no origin/destination Site or physical link identity: Dispatch
     * must independently validate the actual current-held next leg. */
    record PublishedService(BookedService booked, Validity validity) {}

    default PublishedService resolveBookedService(Access access, BookedService booked) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }

    interface PickupWindowAccess extends Access {
        /** V113 proposals must still be in the future when the command commits. */
        default boolean futureOnly() { return false; }
    }

    /** Issued for one resolved sender/assignment scope, never granted by an OPS read alone. */
    interface PickupAccess extends PickupWindowAccess {
        void requireSlot(Object resource, BookedService route, UUID slotId, long revision);
    }

    /** Dispatch revalidating an already committed request does not allocate a seat. */
    interface BookedPickupAccess extends PickupAccess {}

    default boolean continuousPickup() { return false; }

    /** Trusted V88 configuration. Capacity here is a limit, never proof of a vacancy. */
    record PickupSlot(UUID id, long revision, UUID stationId, long stationVersion, String zone,
                      Instant startsAt, Instant endsAt, Instant effectiveFrom, Instant effectiveTo,
                      int capacity) {}
    record PickupOffer(PublishedService publication, PickupSlot slot, Instant observedAt) {}

    /** Discovery is advisory. Quote and Booking must acquire the exact slot lock separately. */
    interface ScheduleAccess extends PickupWindowAccess {
        void requireService(Object resource, BookedService service);
    }
    record Schedule(PublishedService publication, java.util.List<PickupSlot> slots, Instant observedAt,
                    boolean hasMore) {
        public Schedule { slots = java.util.List.copyOf(slots); }
    }

    /** Order Network before the request lock, without requiring a still-saleable slot on replay. */
    default void lockPickupNetwork(ScheduleAccess access, BookedService service, String environment) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }

    default Schedule schedule(ScheduleAccess access, BookedService service, String environment, int page) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }

    interface LockedPickupNetwork {
        /** Only after the request lock for commands. The slot lock is held until transaction end. */
        PickupOffer current(Object resource);
    }

    /** Acquires the V45/V56 shared Network lock before a request or slot lock.
     * The caller retains its private IAM and Network candidate checks through commit. */
    default <T> T withPickupNetwork(PickupAccess access, BookedService route, UUID slotId, long revision,
                                   Function<LockedPickupNetwork,T> action) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }

    /** Legacy availability alone is insufficient for a time-sensitive mutation.
     * Old implementations fail closed rather than invent an unbounded validity window. */
    default Resolution resolve(Access access, String fromAreaCode, String toAreaCode, String serviceCode) {
        throw new CoverageAdministration.Failure(CoverageAdministration.Code.SERVICE_UNAVAILABLE);
    }
}
