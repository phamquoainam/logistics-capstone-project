package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.UUID;
import java.util.function.Consumer;

/** New Pickup Booking transaction only. Replay resolves the existing receipt before this point. */
public interface FreshPickupBookings {
    interface SlotAccess {
        void requireCurrent(Object resource, PickupRequestReads.Ref slot);
    }

    /** Candidate slot revisions bound to one current sender and route. No other request details. */
    default java.util.Set<PickupRequestReads.Ref> vacancies(Object resource, String environment, String policy,
            java.util.List<PickupRequestReads.Ref> slots, SlotAccess access) {
        throw new IllegalStateException("PICKUP_SCHEDULE_UNAVAILABLE");
    }

    /** Quote and fresh Booking only. Never reserves a slot or exposes another sender's load. */
    default void requireVacancy(Object resource, PickupRequestReads.Ref slot, SlotAccess access) {
        throw new IllegalStateException("PICKUP_SLOT_UNAVAILABLE");
    }

    /** Workflow holds CHANGE before any parcel lock. Recheck sender, request, slot and route. */
    interface Admission {
        void requireFresh(Object resource, UUID operation, Snapshot expected);
    }

    /** The confirmed Shipment, immutable Quote and original receipt must already be present. */
    void initialize(Object resource, UUID operation, Snapshot expected, Admission admission,
                    Consumer<Current> initializeDelivery);
}
