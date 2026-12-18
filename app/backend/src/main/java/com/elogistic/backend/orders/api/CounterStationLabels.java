package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CounterBookingReads.Booking;

/** J3 Station only. PDF bytes are private print output, never a receipt, public tracking or custody authority. */
public interface CounterStationLabels {
    interface Access extends CounterBookingReads.Access {
        /** The issuer holds the exact OPS session, current Station, original counter revision and committed
         * cash receipt for this booking. Its private checks must survive the callback until commit. */
        void requireLabel(Object resource, Booking confirmed);
    }

    /** Use the original confirmed Booking, not a scanned subset. Release the bytes only after commit. */
    byte[] render(Access access, Booking expected);
}
