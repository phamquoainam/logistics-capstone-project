package com.elogistic.backend.merchant;

import com.elogistic.backend.merchant.api.CoverageAdministration.Failure;
import com.elogistic.backend.merchant.api.OperationsCoverageReads.*;
import com.elogistic.backend.merchant.internal.infrastructure.JdbcOperationsCoverageReads;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** No configuration is installed. Check lock ownership and fail closed on an absent slot. */
public final class PickupOfferPostgresCases {
    private PickupOfferPostgresCases() {}

    public static void missingSlot(DataSource source) {
        var window = new AtomicReference<LockedPickupNetwork>();
        var resource = new AtomicReference<Object>();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var jdbc = new JdbcTemplate(source);
        var coverage = new JdbcOperationsCoverageReads(source, true, "TEST");
        var slot = UUID.randomUUID();
        var route = new BookedService("SIM-V1", "ROAD_STANDARD", "SIM-A1", "SIM-A2");
        var access = new PickupAccess() {
            public void requireCurrent(Object physical) { assertSame(resource.get(), physical); }
            public void requireSlot(Object physical, BookedService selected, UUID target, long revision) {
                requireCurrent(physical);
                assertSame(route, selected);
                assertEquals(slot, target);
                assertEquals(1, revision);
            }
        };
        assertThrows(Failure.class, () -> coverage.withPickupNetwork(access,route,slot,1,w -> fail()));
        tx.executeWithoutResult(status -> {
            Object physical = TransactionSynchronizationManager.getResource(source);
            resource.set(physical);
            assertThrows(Failure.class, () -> coverage.withPickupNetwork(access,route,slot,1,locked -> {
                window.set(locked);
                assertEquals(1L,jdbc.queryForObject("""
                        SELECT count(*) FROM pg_locks WHERE pid=pg_backend_pid() AND locktype='advisory'
                          AND classid=730021 AND objid=1 AND objsubid=2 AND mode='ShareLock' AND granted
                        """,Long.class));
                assertThrows(Failure.class, () -> locked.current(new Object()));
                return locked.current(physical);
            }));
            assertNotNull(window.get());
            assertEquals(1L,jdbc.queryForObject("""
                    SELECT count(*) FROM pg_locks,
                       (SELECT hashtextextended('merchant.pickup_slot_revision/v1:' || ?::uuid::text,0) AS key) s
                    WHERE pid=pg_backend_pid() AND locktype='advisory' AND mode='ExclusiveLock' AND granted
                      AND objsubid=1 AND classid::bigint=((s.key >> 32) & 4294967295)
                      AND objid::bigint=(s.key & 4294967295)
                    """,Long.class,slot));
            assertTrue(status.isRollbackOnly());
            status.setRollbackOnly();
        });
        assertThrows(Failure.class, () -> window.get().current(resource.get()));
    }
}
