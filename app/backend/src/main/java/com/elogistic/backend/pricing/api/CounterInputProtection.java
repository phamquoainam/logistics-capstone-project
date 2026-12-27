package com.elogistic.backend.pricing.api;

import java.util.UUID;

/** Internal server port. Wire only a key set explicitly authorized for Station input. */
public interface CounterInputProtection {
    String activeKey();
    byte[] authenticate(String keyId, UUID transaction, String canonicalStationInput);
}
