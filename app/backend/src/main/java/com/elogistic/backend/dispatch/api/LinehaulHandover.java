package com.elogistic.backend.dispatch.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Accepted OPS-07.b two-sided origin handover. Assignment, scans and Driver
 * confirmation alone never change custody. Native IDs come from admission.
 * Deployment is default-off pending the genuine Mobile and recorded-label source.
 */
public interface LinehaulHandover {
    interface OpsAccess extends CourierSites.Access {
        UUID sessionId();
        long securityVersion();
        UUID requestId();
    }
    interface CourierAccess extends LinehaulPlanning.CourierAccess {}
    enum Operation { SCAN, CONFIRM }
    enum ScanKind { SEAL, PARCEL }
    record Scan(ScanKind kind, String value) {}
    /** An authenticated manual attestation, not sensor/vehicle-provider evidence. */
    record Checklist(boolean vehicleChecked, boolean loadChecked) {}
    record Command(UUID tripId, long expectedVersion, Scan scan, Checklist checklist) {}
    /** Only the current caller's scans for the current assignment revision. */
    record ScanProgress(boolean sealVerified, List<UUID> parcelIds) {
        public ScanProgress { parcelIds=List.copyOf(parcelIds); }
    }
    record Completed(UUID movementId, long tripVersion, Instant confirmedAt) {}
    record Workspace(LinehaulPlanning.Trip trip, ScanProgress scans,
                     boolean driverConfirmed, Completed handover, boolean canHandover) {}
    record Page(UUID siteId, List<LinehaulPlanning.Summary> items, long total,
                UUID nextAfter, boolean canHandover) {
        public Page { items=List.copyOf(items); }
    }
    record Result(Workspace workspace, LinehaulPlanning.Receipt receipt) {}

    /**
     * Dispatch-issued, thread/physical-transaction/lifetime-bound view. A recorded
     * binding proves only this caller's own immutable operation result; it never
     * stands in for present possession. Orders owns its separate label reader.
     */
    interface View {
        Workspace workspace();
        /** Null for a read; immutable own-operation receipt for command/recovery. */
        LinehaulPlanning.Receipt receipt();
        void requireCurrent(Object physicalTransactionResource);
        void requireHeld(UUID parcelId, UUID shipmentId);
        void requireRecorded(UUID parcelId, UUID shipmentId);
        /** Current exact-origin OPS detail of a genuine committed movement/set;
         * never current holdings or another actor's original-key receipt. */
        default void requireCommittedOrigin(UUID parcelId, UUID shipmentId) {
            throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.RESOURCE_NOT_FOUND);
        }
    }
    Page list(OpsAccess access, UUID siteId, UUID after, int limit);
    <T> T detail(OpsAccess access, UUID siteId, UUID tripId, Function<View,T> work);
    /** Explicit six-state original-site read. Committed membership is separate
     * from current holdings; legacy implementations remain unavailable. */
    default <T>T detailLifecycle(OpsAccess access,UUID siteId,UUID tripId,Function<View,T> work){
        throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);
    }
    <T> T command(OpsAccess access, UUID siteId, UUID originalKey, Operation operation,
                  Command command,
                  Function<StationNetworkRoutes.Route,StationSorting.CoverageWindow> coverage,
                  Function<View,T> work);
    /** Owning pre-command Trip supplies exact original bindings for whole-service
     * coverage. The native command still validates/locks the source and atomically
     * records the resulting receipt; no mutable Trip read is held across its own
     * custody transition. Legacy adapters fail closed. */
    default <T>T commandWithSource(OpsAccess access,UUID siteId,UUID originalKey,Operation operation,
        Command command,Function<LinehaulPlanning.Trip,StationSorting.CoverageWindow> coverage,Function<View,T> work){
        throw new LinehaulPlanning.Failure(LinehaulPlanning.Code.TRANSFER_UNAVAILABLE);
    }
    <T> T recover(OpsAccess access, UUID siteId, UUID originalKey, Function<View,T> work);
    LinehaulPlanning.CourierPage courierList(CourierAccess access, UUID after, int limit);
    <T> T courierDetail(CourierAccess access, UUID tripId, Function<View,T> work);
    <T> T courierCommand(CourierAccess access, UUID originalKey, Operation operation,
                         Command command, Function<View,T> work);
    <T> T courierRecover(CourierAccess access, UUID originalKey, Function<View,T> work);
}
