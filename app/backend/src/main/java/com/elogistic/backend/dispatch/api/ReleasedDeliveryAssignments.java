package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;

/** Current physical released possession only. Never grants terminal/POD writes.
 * Acquire after native/physical/Orders and sorted terminal locks, then assignment.
 * No earlier lock or external I/O may be acquired inside this callback. */
public interface ReleasedDeliveryAssignments {
    interface CourierAccess extends DeliveryAssignments.CourierAccess {}
    record Snapshot(StationDeliveryRelease.Reference reference,UUID siteId,UUID courierId,
                    UUID movementId,Instant releasedAt,List<DeliveryAssignments.Item> items) {
        public Snapshot {
            Objects.requireNonNull(reference);id(siteId);id(courierId);id(movementId);Objects.requireNonNull(releasedAt);
            items=List.copyOf(items);var seen=new HashSet<UUID>();
            if(items.isEmpty())throw new StationDeliveryRelease.Failure(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE);
            for(var item:items)if(item.custodyVersion()<2||!seen.add(item.binding().parcelId()))
                throw new StationDeliveryRelease.Failure(StationDeliveryRelease.Code.RELEASE_UNAVAILABLE);
        }
    }
    /** Snapshot/receipt copies are observations. Only the live issued View on its
     * exact original transaction/resource/connection/thread proves possession.
     * Owning native/assignment/release/holder checks remain private through commit;
     * they deliberately do not capture the pre-write Orders terminal NONE. */
    interface View {
        Snapshot snapshot();
        StationParcelReads.Binding binding();
        void requireCurrent(Object originalPhysicalTransactionResource);
        void requireReleased(StationParcelReads.Binding exactBinding);
    }

    /** One live check for adapters that can verify the binding and snapshot together. */
    interface CheckedView extends View {
        Snapshot currentSnapshot(Object resource, StationParcelReads.Binding exactBinding);
    }

    /** Preserve the full sequence on existing providers. The returned copy is not authority. */
    static Snapshot currentSnapshot(View view, Object resource, StationParcelReads.Binding exactBinding) {
        if (view instanceof CheckedView checked) return checked.currentSnapshot(resource, exactBinding);
        view.requireCurrent(resource);
        view.requireReleased(exactBinding);
        return view.snapshot();
    }
    <T>T withCurrent(CourierAccess access,StationDeliveryRelease.Reference reference,
                    StationParcelReads.Binding binding,Function<View,T> work);
    private static void id(UUID value){
        if(value==null||value.equals(new UUID(0,0)))throw new StationDeliveryRelease.Failure(StationDeliveryRelease.Code.VALIDATION_FAILED);
    }
}
