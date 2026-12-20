package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CounterBookingReads.Booking;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.time.Instant;
import java.util.UUID;

/** Internal J3 Station only. Never pass a browser-supplied acceptance or a copied proof. */
public interface CounterStationIntake {
    interface Access extends CounterBookingReads.Access {
        /** Live OPS admission, exact locked revision, operator, Station and original committed cash evidence. */
        void requireIntake(Object physical, Booking booking);
    }

    /** Dispatch supplies the just-written acceptance after verifying the exact physical scans and custody.
     * Retain locks and private currentness checks through commit. Replay follows the Dispatch receipt path. */
    interface Accepted extends Access {
        Acceptance requireAcceptance(Object physical, Booking booking);
    }

    record Acceptance(UUID id, long expectedVersion, String stationCode, Instant occurredAt) {
        public Acceptance {
            if (id==null || id.equals(new UUID(0,0)) || expectedVersion!=0 || stationCode==null
                    || stationCode.isBlank() || stationCode.length()>32 || occurredAt==null
                    || occurredAt.getNano()%1000!=0)
                throw new IllegalArgumentException("COUNTER_ACCEPTANCE_INVALID");
        }
        @Override public String toString() { return "CounterAcceptance[redacted]"; }
    }

    Binding resolve(Access access, Booking booking, String barcode);
    void append(Accepted access, Booking booking);
}
