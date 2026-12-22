package com.elogistic.backend.finance.internal.domain;

import com.elogistic.backend.finance.internal.domain.CodReconciliationDay.EvidenceTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.elogistic.backend.finance.internal.domain.CodReconciliationDay.earliestMatchDay;
import static com.elogistic.backend.finance.internal.domain.CodReconciliationDay.firstVisible;
import static org.junit.jupiter.api.Assertions.*;

class CodReconciliationDayTests {
    private final ZoneId zone = ZoneId.of("Asia/Ho_Chi_Minh");
    private final CodReconciliationDay day = new CodReconciliationDay(LocalDate.of(2026, 12, 31), zone);
    private final Instant midnight = Instant.parse("2026-12-31T17:00:00Z");
    private final Instant before = midnight.minusNanos(1000);
    private final EvidenceTime early = new EvidenceTime(before, before);
    private final EvidenceTime late = new EvidenceTime(before, midnight);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final List<UUID> expected = List.of(first, second);
    private final Map<UUID, EvidenceTime> pods = Map.of(first, early, second, early);

    @Test
    void includesLocalStartAndExcludesExactMidnightAtYearEnd() {
        assertEquals(Instant.parse("2026-12-30T17:00:00Z"), day.start());
        assertEquals(midnight, day.cutoff());
        assertEquals(day, firstVisible(zone, new EvidenceTime(day.start(), day.start())));
        assertTrue(day.knownBeforeCutoff(early));
        var boundary = new EvidenceTime(midnight, midnight);
        assertFalse(day.knownBeforeCutoff(boundary));
        assertEquals(LocalDate.of(2027, 1, 1), firstVisible(zone, boundary).date());
    }

    @Test
    void usesConfiguredZoneAndNextLocalMidnightInsteadOfFixedDuration() {
        assertEquals(day.date(), firstVisible(ZoneOffset.UTC, late).date());
        assertNotEquals(day.date(), firstVisible(zone, late).date());
        var berlin = ZoneId.of("Europe/Berlin");
        var spring = new CodReconciliationDay(LocalDate.of(2026, 3, 29), berlin);
        var autumn = new CodReconciliationDay(LocalDate.of(2026, 10, 25), berlin);
        assertEquals(Duration.ofHours(23), Duration.between(spring.start(), spring.cutoff()));
        assertEquals(Duration.ofHours(25), Duration.between(autumn.start(), autumn.cutoff()));
    }

    @Test
    void lateEvidenceDoesNotBackdateOrRewriteOriginalTimes() {
        assertFalse(day.knownBeforeCutoff(late));
        assertFalse(day.knownBeforeCutoff(new EvidenceTime(midnight, before)));
        var following = firstVisible(zone, late);
        assertTrue(following.knownBeforeCutoff(late));
        assertTrue(following.knownBeforeCutoff(early));
        assertEquals(before, late.occurredAt());
        assertEquals(midnight, late.recordedAt());
    }

    @Test
    void everyRequiredMilestoneCanDelayTheMatchIndependently() {
        assertEquals(day, earliestMatchDay(zone, expected, pods, early, early, early, early));
        var next = firstVisible(zone, late);
        assertEquals(next, earliestMatchDay(zone, expected, pods, late, early, early, early));
        assertEquals(next, earliestMatchDay(zone, expected, pods, early, late, early, early));
        assertEquals(next, earliestMatchDay(zone, expected, pods, early, early, late, early));
        assertEquals(next, earliestMatchDay(zone, expected, pods, early, early, early, late));
        var lastPod = new EvidenceTime(before, midnight.plusSeconds(86400));
        assertEquals(firstVisible(zone, lastPod), earliestMatchDay(zone, expected,
                Map.of(second, lastPod, first, early), early, late, early, early));
    }

    @Test
    void rejectsMissingExtraForeignOrDuplicateParcelBindings() {
        for (var incomplete : List.of(Map.of(first, early), Map.of(first, early, UUID.randomUUID(), early),
                Map.of(first, early, second, early, UUID.randomUUID(), early))) {
            assertThrows(IllegalArgumentException.class,
                    () -> earliestMatchDay(zone, expected, incomplete, early, early, early, early));
        }
        assertThrows(IllegalArgumentException.class,
                () -> earliestMatchDay(zone, List.of(first, first, second), pods, early, early, early, early));
        assertThrows(IllegalArgumentException.class,
                () -> earliestMatchDay(zone, List.of(), Map.of(), early, early, early, early));
    }

    @Test
    void missingEvidenceOrPolicyCannotYieldABusinessDay() {
        assertThrows(NullPointerException.class, () -> new EvidenceTime(before, null));
        assertThrows(NullPointerException.class, () -> new EvidenceTime(null, midnight));
        assertThrows(NullPointerException.class, () -> firstVisible(null, late));
        assertThrows(NullPointerException.class,
                () -> earliestMatchDay(zone, expected, pods, early, early, early, null));
        assertThrows(IllegalArgumentException.class,
                () -> new CodReconciliationDay(LocalDate.of(2011, 12, 30), ZoneId.of("Pacific/Apia")));
    }
}
