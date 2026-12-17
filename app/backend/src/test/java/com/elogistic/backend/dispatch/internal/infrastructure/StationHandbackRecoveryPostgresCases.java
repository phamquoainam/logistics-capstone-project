package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Committed;
import com.elogistic.backend.dispatch.internal.application.StationHandbackReview.Target;
import com.elogistic.backend.dispatch.internal.application.StationReceivingScope;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Receipt;
import com.elogistic.backend.dispatch.internal.domain.StationHandback.Scan;
import com.elogistic.backend.orders.api.HandbackRequestReads.Designation;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;

import static org.junit.jupiter.api.Assertions.*;

/** Supply a freshly authorized Ops transaction per invocation, after both parcels moved. */
public final class StationHandbackRecoveryPostgresCases {
    private StationHandbackRecoveryPostgresCases() {}

    @FunctionalInterface
    public interface Transactions {
        Receipt execute(Work work);
    }

    @FunctionalInterface
    public interface Work {
        Receipt apply(Object resource, OpsAccess clerk, StationReceivingScope scope);
    }

    public static void verify(DataSource source, Transactions calls, Designation original,
                              Committed confirmed, List<Scan> scans, StationHandbackReceiptPostgresCases.Recorded saved) {
        var enabled = new AtomicBoolean(true);
        var history = new JdbcStationHandbackRecovery(source, enabled::get);
        var selection = scans.stream().map(Scan::id).toList();
        var target = new Target(original.station().id(), original.station().version(), scans.getFirst().clerkId(),
                original.request(), confirmed.confirmed().id());
        Work read = (resource, clerk, scope) -> history.recover(resource, clerk, scope, target, saved.key(),
                selection.reversed(), original, confirmed, scans);
        var receipt = calls.execute(read);
        assertEquals(saved.id(), receipt.id());
        assertEquals(saved.movement(), receipt.movementId());
        assertEquals(saved.key(), receipt.commandKey());
        assertEquals(scans.size(), receipt.items().size());
        assertThrows(DataAccessException.class, () -> calls.execute((tx, clerk, scope) ->
                history.recover(tx, clerk, scope, target, UUID.randomUUID(), selection, original, confirmed, scans)));
        assertThrows(DataAccessException.class, () -> calls.execute((tx, clerk, scope) ->
                history.recover(tx, clerk, scope, target, saved.key(), List.of(selection.getFirst()), original, confirmed, scans)));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, clerk, scope) ->
                history.recover(new Object(), clerk, scope, target, saved.key(), selection, original, confirmed, scans)));
        assertThrows(IllegalStateException.class, () -> calls.execute((tx, clerk, scope) -> {
            var result = read.apply(tx, clerk, scope);
            enabled.set(false);
            return result;
        }));
        assertFalse(enabled.get());
        assertThrows(IllegalStateException.class, () -> calls.execute(read));
        enabled.set(true);
        assertEquals(receipt, calls.execute(read));
    }
}
