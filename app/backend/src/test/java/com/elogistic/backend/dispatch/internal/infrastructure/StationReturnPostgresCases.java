package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.api.StationHandbackReads;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Expected;
import com.elogistic.backend.dispatch.api.StationHandbackReads.Selection;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** V95.14–16 after committed receipt. Each invocation must open a new authenticated OPS transaction. */
public final class StationReturnPostgresCases {
    private StationReturnPostgresCases() {}

    public static void verify(DataSource source, Consumer<Consumer<OpsAccess>> transactions,
                              UUID station, Selection locked) {
        checkUuidOrder(locked);
        var escaped = new AtomicReference<StationHandbackReads.Proof>();
        var enabled = new AtomicBoolean(true);
        Consumer<Boolean> read = disableBeforeCommit -> transactions.accept(actor -> {
            var port = JdbcStationHandbackRecovery.currentReturns(source, enabled::get, actor, station);
            var resource = TransactionSynchronizationManager.getResource(source);
            port.withCurrent((holder, action) -> {
                actor.requireCurrent(holder);
                assertEquals(locked, action);
            }, locked, proof -> {
                escaped.set(proof);
                var rows = proof.requireCurrent(resource, locked);
                assertEquals(locked.parcels(), rows.stream()
                        .map(r -> new Expected(r.parcel().parcelId(), r.designation())).toList());
                assertTrue(rows.stream().allMatch(r -> station.equals(r.station().id())
                        && locked.shipmentId().equals(r.parcel().shipmentId())));
                return true;
            });
            if (disableBeforeCommit) enabled.set(false);
        });
        read.accept(false);
        assertNotNull(escaped.get());
        assertThrows(IllegalStateException.class, () -> escaped.get().requireCurrent(null, locked));
        assertThrows(RuntimeException.class, () -> read.accept(true));
        assertFalse(enabled.get(), "The second read must reach the pre-commit boundary");
    }

    private static void checkUuidOrder(Selection locked) {
        var low = new Expected(UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff"), new Revision(UUID.randomUUID(), 1));
        var high = new Expected(UUID.fromString("80000000-0000-0000-0000-000000000000"), new Revision(UUID.randomUUID(), 2));
        var sample = new Selection(locked.action(), locked.shipmentId(), List.of(high, low));
        var json = JsonMapper.builder().build().readTree(JdbcStationHandbackJournal.returnInput(sample));
        var expected = json.get("expected");
        assertEquals(low.parcelId().toString(), expected.get(0).get("parcelId").asString());
        assertEquals(high.parcelId().toString(), expected.get(1).get("parcelId").asString());
        assertEquals(high.designation().id().toString(), expected.get(1).get("designationId").asString());
    }
}
