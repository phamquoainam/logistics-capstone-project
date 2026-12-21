package com.elogistic.backend.dispatch.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulHandover.OpsAccess;
import com.elogistic.backend.orders.api.FailedDeliveryReads.Revision;
import com.elogistic.backend.orders.api.ReturnRoutingReads;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Handback;
import com.elogistic.backend.orders.api.ReturnRoutingReads.Selection;
import com.elogistic.backend.orders.api.StationParcelReads.Binding;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** Call on an isolated, migrated database with the real runtime DataSource. No session is provisioned. */
public final class ReturnPlanningPostgresCases {
    private ReturnPlanningPostgresCases() {}

    public static void verifyUnissued(DataSource source, ReturnRoutingReads orders) {
        var station = UUID.randomUUID();
        var shipment = UUID.randomUUID();
        var binding = new Binding(UUID.randomUUID(), shipment);
        var selected = new Selection(new Revision(UUID.randomUUID(), 2), shipment, List.of(binding));
        var rows = List.of(new Handback(binding, new Revision(UUID.randomUUID(), 1), UUID.randomUUID()));
        var actor = new OpsAccess() {
            final UUID account = UUID.randomUUID(), session = UUID.randomUUID(), request = UUID.randomUUID();
            public UUID accountId() { return account; }
            public UUID sessionId() { return session; }
            public long securityVersion() { return 1; }
            public UUID requestId() { return request; }
            public void requireCurrent(Object resource) {
                assertSame(TransactionSynchronizationManager.getResource(source), resource);
            }
        };
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        for (boolean enabled : List.of(false, true)) {
            assertThrows(UnexpectedRollbackException.class, () -> tx.executeWithoutResult(status -> {
                var journal = new JdbcStationHandbackJournal(source, () -> enabled);
                Runnable check = () -> journal.checkPlanning(actor, station, orders, selected, rows,
                        (holder,route) -> fail("Unissued session reached Network"));
                if (enabled) {
                    var error = assertThrows(DataAccessException.class, check::run);
                    var sql = assertInstanceOf(SQLException.class, error.getMostSpecificCause());
                    assertEquals("42501", sql.getSQLState());
                    assertTrue(sql.getMessage().contains("RETURN_PLANNER_REQUIRED"));
                } else {
                    assertThrows(IllegalStateException.class, check::run);
                }
                assertTrue(status.isRollbackOnly());
            }));
        }
    }
}
