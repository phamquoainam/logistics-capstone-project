package com.elogistic.backend.orders.api;

import com.elogistic.backend.orders.api.CounterBookingReads.Scope;
import com.elogistic.backend.orders.api.ShippingDrafts.Input;
import com.elogistic.backend.pricing.api.PilotQuotes.Route;

/** Station only. The owning workflow verifies admission, coverage and consent separately. */
public interface CounterStationInputs {
    record Selection(Scope scope, Route route, String service, boolean ordinaryGoods, boolean nonCod, Input snapshot) {
        @Override public String toString() { return "CounterSelection[redacted]"; }
    }

    /** Only the key identifier and MAC may leave the Quote/Booking boundary for Dispatch. */
    record Fingerprint(String keyId, byte[] digest) {
        public Fingerprint {
            if (keyId == null || !keyId.matches("[A-Za-z0-9_-]{1,64}") || digest == null || digest.length != 32)
                throw new IllegalArgumentException("COUNTER_INPUT_INVALID");
            digest = digest.clone();
        }
        @Override public byte[] digest() { return digest.clone(); }
        @Override public String toString() { return "CounterInput[redacted]"; }
    }

    Fingerprint fingerprint(Selection selected);
    void verify(Selection selected, Fingerprint locked);
    com.elogistic.backend.pricing.api.CounterQuotes.Input forPricing(Selection selected, Fingerprint locked);
}
