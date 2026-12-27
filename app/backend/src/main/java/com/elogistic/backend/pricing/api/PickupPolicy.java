package com.elogistic.backend.pricing.api;

import java.time.Instant;

/** Deployment-selected tariff window, distinct from mutable availability of individual slots. */
public record PickupPolicy(String environment, String version, String service, String tariffVersion,
                           long surchargeVnd, Instant startsAt, Instant endsAt, boolean roadOptions) {
    public PickupPolicy(String environment, String version, String service, String tariffVersion,
                        long surchargeVnd, Instant startsAt, Instant endsAt) {
        this(environment,version,service,tariffVersion,surchargeVnd,startsAt,endsAt,false);
    }

    public PickupPolicy {
        if (roadOptions && (!"TEST".equals(environment) || !"ROAD_STANDARD".equals(service) || surchargeVnd != 0))
            throw new IllegalArgumentException("ROAD_PICKUP_TEST_REQUIRED");
        if (environment == null || environment.isBlank() || version == null || version.isBlank()
                || !version.equals(version.strip()) || version.length() > 64
                || service == null || service.isBlank() || tariffVersion == null || tariffVersion.isBlank()
                || surchargeVnd < 0 || startsAt == null || endsAt == null || !startsAt.isBefore(endsAt))
            throw new IllegalArgumentException("PICKUP_POLICY_INVALID");
    }
}
