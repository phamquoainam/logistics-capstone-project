package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.PickupRequestReads.Current;
import com.elogistic.backend.orders.api.PickupRequestReads.Snapshot;
import java.util.UUID;
import java.util.function.Consumer;

/** New Pickup Booking transaction only. Replay resolves the existing receipt before this point. */
public interface FreshPickupBookings {
    /** Workflow holds CHANGE before any parcel lock. Recheck sender, request, slot and route. */
    interface Admission {
        void requireFresh(Object resource, UUID operation, Snapshot expected);
    }

    /** The confirmed Shipment, immutable Quote and original receipt must already be present. */
    void initialize(Object resource, UUID operation, Snapshot expected, Admission admission,
                    Consumer<Current> initializeDelivery);
}
