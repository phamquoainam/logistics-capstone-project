package com.elogistic.backend.dispatch.api;

import com.elogistic.backend.orders.api.TerminalDeliveryFacts;

/** Initial absence from a genuine new Booking, never an assignment mutation. */
public interface DeliveryAssignmentBaselines {
    void initializeFresh(TerminalDeliveryFacts.BookingView booking);
}
