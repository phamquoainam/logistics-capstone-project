package com.elogistic.backend.platform.api;

import java.time.Instant;
import java.util.List;

/** D8 metadata only. Callers supply callback-scoped authority, never request parameters. */
public interface AdminConfigurationFacts {
    List<String> KEYS=List.of("identity.admin-dashboard.enabled","identity.admin-onboarding.enabled",
        "identity.iam-onboarding.enabled","identity.iam-onboarding.delivery-enabled",
        "identity.staff-directory.enabled","identity.security-events.enabled",
        "identity.iam-operations-read.enabled","merchant.admin-governance.enabled");
    interface Access { void requireConfigurationRead(); String environment(); }
    record Flag(String key,String owner,String schema,String sensitivity,boolean configuredEnabled) {}
    record Snapshot(String environment,Instant capturedAt,List<Flag> flags) {
        public Snapshot { flags=List.copyOf(flags); }
    }
    final class Unavailable extends RuntimeException { public Unavailable(){super("SERVICE_UNAVAILABLE");} }
    Snapshot read(Access access);
}
