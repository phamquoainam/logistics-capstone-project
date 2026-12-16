package com.elogistic.backend.dispatch.internal.domain;

import com.elogistic.backend.dispatch.api.CarrierNetworkReads.SiteDetail;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.dispatch.internal.domain.PickupStationHours.covers;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PickupStationHoursTests {
    // Monday 00:00 UTC+7 is still Sunday UTC.
    private final Instant midnight = Instant.parse("2026-12-13T17:00:00Z");
    private final Instant noon = midnight.plusSeconds(12 * 3600);
    private final String zone = "Asia/Ho_Chi_Minh";

    private SiteDetail site(String type, String state, String timezone, Instant until, String... intervals) {
        return new SiteDetail(UUID.randomUUID(), "TEST", "Station", type, state, 2, null, "A1", null, null,
                timezone, Map.of("MON", List.of(intervals)), List.of("SITE_READ"), midnight, until,
                "SIMULATION", List.of());
    }

    @Test void usesStationLocalWeekdayAndExactEffectiveBounds() {
        var station = site("STATION", "ACTIVE", zone, noon, "00:00-18:00");
        assertTrue(covers(station, midnight, noon));
        assertFalse(covers(station, midnight.minusSeconds(1), noon));
        assertFalse(covers(station, midnight, noon.plusNanos(1)));
        assertFalse(covers(station, noon, noon));
        assertFalse(covers(station, noon, midnight));
    }

    @Test void distinguishesContinuousHoursFromALunchBreakEvenWhenEndpointsAreOpen() {
        var shifts = site("STATION", "ACTIVE", zone, null, "08:00-12:00", "13:00-17:00");
        assertTrue(covers(shifts, noon.minusSeconds(3600), noon));
        assertTrue(covers(shifts, noon.plusSeconds(3600), noon.plusSeconds(7200)));
        assertFalse(covers(shifts, noon.minusSeconds(3600), noon.plusSeconds(7200)));
        assertFalse(covers(shifts, noon.minusSeconds(3600), noon.plusNanos(1)));
        var contiguous = site("STATION", "ACTIVE", zone, null, "08:00-12:00", "12:00-17:00");
        assertTrue(covers(contiguous, noon.minusSeconds(3600), noon.plusSeconds(7200)));
    }

    @Test void rejectsInactiveWrongTypeOrMissingAndInvalidScheduleFacts() {
        assertFalse(covers(null, midnight, noon));
        for (var invalid : List.of(
                site("STATION", "INACTIVE", zone, null, "00:00-18:00"),
                site("HUB", "ACTIVE", zone, null, "00:00-18:00"),
                site("STATION", "ACTIVE", "Not/AZone", null, "00:00-18:00"),
                site("STATION", "ACTIVE", zone, null),
                site("STATION", "ACTIVE", zone, null, "00:00-24:00"),
                site("STATION", "ACTIVE", zone, null, "00:00-13:00", "12:00-17:00"),
                site("STATION", "ACTIVE", zone, null, "00:00-13:00", "bad"))) {
            assertFalse(covers(invalid, midnight, noon));
        }
        var monday = site("STATION", "ACTIVE", zone, null, "00:00-23:59");
        assertFalse(covers(monday, noon, noon.plusSeconds(86400)));
        assertFalse(covers(monday, midnight.plusSeconds(86400), noon.plusSeconds(86400)));
    }
}
