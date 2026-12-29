package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Roster;
import com.elogistic.backend.dispatch.api.PickupCourierSchedule.Shift;
import com.elogistic.backend.dispatch.api.PickupPoolReads.Candidates;
import com.elogistic.backend.orders.api.PickupRequestReads.Ref;
import com.elogistic.backend.orders.api.PickupRequestReads.Slot;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PickupRecommendationTests {
    @Test void mostRemainingWinsOnlyOnCompletePagesAndNeverChangesLockOrCursorOrder() {
        var site = new Ref(UUID.randomUUID(), 1);
        var request = new Ref(UUID.randomUUID(), 1);
        var slot = new Slot(new Ref(UUID.randomUUID(), 1), Instant.EPOCH,
                Instant.EPOCH.plusSeconds(3600), ZoneId.of("Asia/Ho_Chi_Minh"));
        var actor = new UUID(0, 1);
        var first = new UUID(0, 2);
        var best = new UUID(0, 3);
        var tied = new UUID(0, 4);
        var excluded = new UUID(0, 5);
        var roster = new Roster("TEST", 1, List.of(best, first, actor, tied, excluded).stream()
                .map(id -> new Shift(id, site, slot, 10, List.of())).toList());
        Function<UUID,Optional<JdbcPickupPool.Candidate>> resolve = id -> id.equals(excluded)
                ? Optional.empty() : Optional.of(new JdbcPickupPool.Candidate("Test", id.equals(first) ? 1 : 4));
        var page = JdbcPickupPool.options(new Candidates(site, request, null, 3), slot, roster, actor, resolve);
        assertEquals(best, page.recommendedCourierId());
        assertEquals(List.of(first, best, tied), page.items().stream().map(row -> row.id()).toList());
        var partial = JdbcPickupPool.options(new Candidates(site, request, null, 2), slot, roster, actor, resolve);
        assertEquals(best, partial.nextAfter());
        assertNull(partial.recommendedCourierId());
        assertNull(JdbcPickupPool.options(new Candidates(site, request, best, 2), slot, roster, actor, resolve)
                .recommendedCourierId());
    }
}
