package com.elogistic.backend.pricing.internal.application;

import com.elogistic.backend.pricing.api.CounterInputProtection;
import com.elogistic.backend.pricing.internal.application.port.PilotQuoteStore;
import java.util.Objects;
import java.util.UUID;

/** No auto-registration or fallback to a Customer key ring. */
public final class StationInputProtection implements CounterInputProtection {
    private final PilotQuoteStore authorized;

    public StationInputProtection(PilotQuoteStore authorized) {
        this.authorized = Objects.requireNonNull(authorized);
    }

    @Override public String activeKey() { return authorized.activeKey(); }

    @Override public byte[] authenticate(String keyId, UUID transaction, String canonicalStationInput) {
        if (canonicalStationInput == null || canonicalStationInput.isEmpty())
            throw new IllegalArgumentException("COUNTER_INPUT_REQUIRED");
        return authorized.fingerprint(keyId, transaction, "J3_STATION_INPUT_V1\n" + canonicalStationInput);
    }
}
