package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupPoolReads.Summary;
import com.elogistic.backend.orders.api.PickupRequestReads.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OperationsPickupSummaryTests {
    @Test void countsCurrentUnassignedSlotsAcrossFilteredWindows() {
        var now = Instant.parse("2026-12-01T01:00:00Z");
        var station = new Ref(UUID.randomUUID(), 2);
        var old = new Ref(station.id(), 1);
        var items = IntStream.rangeClosed(1, 29).mapToObj(i -> {
            var request = new Ref(new UUID(0, i), 1);
            var start = now.plusSeconds(i == 26 ? -60 : i == 27 ? 0 : 60);
            var slot = new Slot(new Ref(UUID.randomUUID(), 1), start, start.plusSeconds(60), ZoneOffset.UTC);
            return new PoolCandidate(request, i <= 25 ? old : station, slot, 4, "A",
                    new PoolCursor(now.minusSeconds(300), request.id()));
        }).toList();
        var result = JdbcPickupPool.summarize(station, now, cursor -> {
            if (cursor == null) return new PoolBatch(items.subList(0, 25), true);
            assertEquals(items.get(24).cursor(), cursor);
            return new PoolBatch(items.subList(25, 29), false);
        }, item -> !item.request().equals(items.getLast().request()));
        assertEquals(new Summary(2, 1, 1), result);
    }
}
