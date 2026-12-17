package com.elogistic.backend.orders.api;

import com.elogistic.backend.pricing.api.BusinessQuotes.CodSelection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Private Business Drop-off Booking terms for a released COD load. No HTTP DTO. */
public interface PendingCodBookings {
    /** Internal routing only. Discovery needs the exact held anchor. The full read
     * needs a current same-site proof for every booked parcel in the same transaction. */
    interface BeforeRelease {
        Optional<List<StationParcelReads.Binding>> requiredGroup(StationParcelReads.Access access,
                StationParcelReads.Binding anchor);
        Booking requireComplete(StationParcelReads.Access access, String environment,
                List<StationParcelReads.Binding> selected);
    }

    interface Access {
        /** Require the issued Native admission, READ grants and every current release.
         * Caller holds the ordered Orders locks and retains private checks through commit. */
        void requireReleased(Object resource, String environment, UUID shipment, List<UUID> parcels);
    }

    record Booking(UUID shipment, UUID organization, UUID quote, UUID operation, CodSelection selection,
                   List<UUID> parcels) {
        public Booking {
            Objects.requireNonNull(selection);
            parcels = parcels.stream().sorted().toList();
            if (parcels.isEmpty() || parcels.stream().distinct().count() != parcels.size()
                    || List.of(shipment, organization, quote, operation).contains(new UUID(0, 0))
                    || parcels.contains(new UUID(0, 0))) throw new IllegalArgumentException("COD_BOOKING_INVALID");
        }
        @Override public String toString() { return "CodBooking[redacted]"; }
    }

    /** Empty only for a verified proper subset. Unknown, foreign and stale facts fail closed. */
    Optional<Booking> findReleased(Access access, String environment, UUID shipment, List<UUID> released);

    enum Mode { COD, NON_COD }

    /** Internal routing only. The workflow must supply both owning checks. The
     * candidate is never exposed before the corresponding live check succeeds. */
    interface Modes {
        Mode verifyMode(CourierDeliveryCompletions.Access admission, StationParcelReads.Binding anchor,
                        Runnable verifyCodLoad, Runnable verifyReleasedParcel);
    }
}
