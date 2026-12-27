package com.elogistic.backend.finance.api;

import java.time.Instant;
import java.util.UUID;

/** Joined J3 Booking only. The amount comes from the consumed tariff, never the operator. */
public interface CounterObligations {
    record Binding(UUID transaction, long version, UUID station, long stationVersion, UUID operator,
                   byte[] inputMac, UUID shipment, UUID quote, long totalVnd, Instant bookedAt) {
        public Binding {
            if (inputMac == null || inputMac.length != 32 || totalVnd < 1 || bookedAt == null)
                throw new IllegalArgumentException("COUNTER_CHARGE_INVALID");
            inputMac = inputMac.clone();
        }
        @Override public byte[] inputMac() { return inputMac.clone(); }
        @Override public String toString() { return "CounterCharge[redacted]"; }
    }

    interface Access { void requireCurrent(Object physical, Binding issued); }
    UUID recordUnpaid(Access access, Binding issued, UUID requestId);
    UUID original(Access access, Binding issued);
}
