package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** J3. Read only a verified, confirmed walk-in Booking. No Customer identity or intake authority. */
public interface CounterBookingReads {
    record Revision(UUID id, long version) {
        public Revision {
            requireId(id);
            if (version < 1) throw new IllegalArgumentException("COUNTER_VERSION_REQUIRED");
        }
    }

    sealed interface Counter permits Station, Partner {
        Revision station();
    }
    record Station(Revision station) implements Counter {
        public Station { Objects.requireNonNull(station); }
    }
    record Partner(Revision station, UUID organization, Revision point, Revision assignment) implements Counter {
        public Partner {
            Objects.requireNonNull(station);
            requireId(organization);
            Objects.requireNonNull(point);
            Objects.requireNonNull(assignment);
        }
    }

    /** Loaded from the original transaction. The current admission must independently match it. */
    record Scope(Revision transaction, Counter counter, UUID operator) {
        public Scope {
            Objects.requireNonNull(transaction);
            Objects.requireNonNull(counter);
            requireId(operator);
        }
        @Override public String toString() { return "CounterScope[redacted]"; }
    }

    /** All parcel identities from the confirmed Booking, independent of the scans observed by Dispatch. */
    record Booking(Scope scope, UUID quote, UUID shipment, long amountVnd, boolean ordinaryGoods,
                   boolean nonCod, Instant bookedAt, List<Binding> parcels) {
        public Booking {
            Objects.requireNonNull(scope);
            requireId(quote);
            requireId(shipment);
            Objects.requireNonNull(bookedAt);
            parcels = List.copyOf(parcels);
            var seen = new HashSet<UUID>();
            if (amountVnd <= 0 || parcels.isEmpty()) throw new IllegalArgumentException("COUNTER_BOOKING_INVALID");
            for (var item : parcels) {
                requireId(item.parcelId());
                if (!shipment.equals(item.shipmentId()) || !seen.add(item.parcelId()))
                    throw new IllegalArgumentException("COUNTER_LOAD_INVALID");
            }
        }
        @Override public String toString() { return "CounterBooking[redacted]"; }
    }

    interface Access {
        void requireBooking(Object resource, Scope issued);
    }

    /** Authenticate before lookup. Retain private locks and currentness through commit. Missing source must fail. */
    Booking confirmed(Access access, Scope issued);

    private static void requireId(UUID value) {
        if (value == null || value.equals(new UUID(0, 0))) throw new IllegalArgumentException("COUNTER_ID_REQUIRED");
    }
}
