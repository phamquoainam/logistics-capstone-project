package com.elogistic.backend.workflow.internal;

import com.elogistic.backend.finance.api.CounterObligations;
import com.elogistic.backend.orders.api.CounterBookings;
import com.elogistic.backend.pricing.api.CounterQuotes;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/** Binds the Finance callback to the exact Orders transaction and consumed Quote. */
public final class CounterBookingFreight implements CounterBookings.Freight {
    private final CounterObligations finance;

    public CounterBookingFreight(CounterObligations finance) {
        this.finance = Objects.requireNonNull(finance);
    }

    @Override public UUID unpaid(CounterQuotes.Input input, UUID shipment, UUID quote, long totalVnd,
                                 Instant bookedAt, UUID requestId, boolean replay, Consumer<Object> check) {
        var charge = new CounterObligations.Binding(input.transaction(), input.version(), input.station(),
                input.stationVersion(), input.operator(), input.inputMac(), shipment, quote, totalVnd, bookedAt);
        CounterObligations.Access authorized = (physical, issued) -> {
            if (issued != charge) throw new IllegalStateException("COUNTER_CHARGE_CHANGED");
            check.accept(physical);
        };
        return replay ? finance.original(authorized, charge) : finance.recordUnpaid(authorized, charge, requestId);
    }
}
