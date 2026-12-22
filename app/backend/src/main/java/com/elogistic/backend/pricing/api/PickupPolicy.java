package com.elogistic.backend.pricing.api;

import java.time.Instant;

/** Deployment-selected tariff window, distinct from mutable availability of individual slots. */
public record PickupPolicy(String environment, String version, String service, String tariffVersion,
                           long surchargeVnd, Instant startsAt, Instant endsAt) {
    public PickupPolicy {
        if (environment == null || environment.isBlank() || version == null || version.isBlank()
                || !version.equals(version.strip()) || version.length() > 64
                || service == null || service.isBlank() || tariffVersion == null || tariffVersion.isBlank()
                || surchargeVnd < 0 || startsAt == null || endsAt == null || !startsAt.isBefore(endsAt))
            throw new IllegalArgumentException("PICKUP_POLICY_INVALID");
    }
}
