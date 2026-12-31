package com.elogistic.backend.platform.api;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Opt-in operating hours for the isolated road TEST installation only. */
public final class TestOperationsCalendar {
    private TestOperationsCalendar() {}

    public static boolean enabled(Environment env) {
        if (!env.getProperty("shipping.pilot.continuous-operations-enabled", Boolean.class, false)) return false;
        if (!"TEST".equals(env.getProperty("shipping.pilot.environment"))
                || !"SANDBOX".equals(env.getProperty("customer.rollout"))
                || !env.getProperty("shipping.pilot.service-booking-enabled", Boolean.class, false)
                || env.acceptsProfiles(Profiles.of("production", "prod"))) {
            throw new IllegalStateException("CONTINUOUS_OPERATIONS_REQUIRES_ROAD_TEST");
        }
        return true;
    }
}
