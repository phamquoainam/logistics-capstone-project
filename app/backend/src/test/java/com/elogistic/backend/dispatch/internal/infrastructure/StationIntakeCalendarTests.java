package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.PilotHandlingFailure;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake.requireCounterHours;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StationIntakeCalendarTests {
    @Test void explicitRoadTestOnlyOpensTheOvernightCounter() {
        var env=new org.springframework.mock.env.MockEnvironment()
                .withProperty("customer.rollout","SANDBOX")
                .withProperty("shipping.pilot.environment","TEST")
                .withProperty("shipping.pilot.service-booking-enabled","true");
        assertEquals(false,com.elogistic.backend.platform.api.TestOperationsCalendar.enabled(env));
        env.setProperty("shipping.pilot.continuous-operations-enabled","true");
        boolean open=com.elogistic.backend.platform.api.TestOperationsCalendar.enabled(env);
        var midnight=Instant.parse("2026-12-31T17:00:00Z");
        for(var at:new Instant[]{midnight.minusNanos(1),midnight,midnight.plusSeconds(3600)})
            for(boolean measured:new boolean[]{true,false}) {
                requireCounterHours(at,true,measured,open);
                assertThrows(PilotHandlingFailure.class,()->requireCounterHours(at,true,measured,false));
            }
        env.setProperty("shipping.pilot.environment","LOCAL");
        assertThrows(IllegalStateException.class,()->com.elogistic.backend.platform.api.TestOperationsCalendar.enabled(env));
        env.setProperty("shipping.pilot.environment","TEST");
        env.setActiveProfiles("production");
        assertThrows(IllegalStateException.class,()->com.elogistic.backend.platform.api.TestOperationsCalendar.enabled(env));
    }
    @Test void standardAndMeasuredShareTheHalfOpenTestCalendar() {
        var opening=Instant.parse("2026-12-31T01:00:00Z");
        var closing=Instant.parse("2026-12-31T11:00:00Z");
        for(boolean measured:new boolean[]{false,true}) {
            for(var at:new Instant[]{opening.minusNanos(1),closing})
                assertEquals(PilotHandlingFailure.Code.INTAKE_POLICY_BLOCKED,assertThrows(PilotHandlingFailure.class,
                        ()->requireCounterHours(at,true,measured)).code());
            requireCounterHours(opening,true,measured);
            requireCounterHours(Instant.parse("2026-12-31T09:00:00Z"),true,measured);
            requireCounterHours(closing.minusNanos(1),true,measured);
        }
        requireCounterHours(closing,false,false);
        assertThrows(PilotHandlingFailure.class,()->requireCounterHours(closing,false,true));
    }
}
