package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.orders.api.PilotHandlingFailure;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.infrastructure.JdbcStationIntake.requireCounterHours;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StationIntakeCalendarTests {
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
