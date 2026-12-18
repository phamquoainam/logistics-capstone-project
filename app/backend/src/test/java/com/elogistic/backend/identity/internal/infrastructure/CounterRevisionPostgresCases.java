package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySessionCommands;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated V98 boundary before Orders V98.1. No customer inputs, signed MAC or Booking in this case. */
final class CounterRevisionPostgresCases {
    static void beforeOrders(JdbcTemplate runtime, JdbcTemplate owner, IdentitySessionCommands.AccessGrant ops,
                             UUID station, long version, UUID versionId) {
        assertFalse(runtime.queryForObject("""
                SELECT has_table_privilege(current_user,'dispatch.counter_transaction_revision',
                    'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')
                """, Boolean.class));
        var transaction = UUID.randomUUID();
        String record = "SELECT dispatch.record_counter_revision(?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        Object[] fields = {ops.accountId(), ops.sessionId(), ops.authVersion(), transaction, 0L, station, version,
                versionId, true, true, "test", new byte[32], UUID.randomUUID(), new byte[32]};
        Object[] wrong = {UUID.randomUUID(), UUID.randomUUID(), ops.authVersion()+1, null, -1L,
                UUID.randomUUID(), version+1, UUID.randomUUID(), false, false};
        for (int i = 0; i < wrong.length; i++) {
            var bad = fields.clone();
            bad[i] = wrong[i];
            denied("42501", () -> runtime.queryForObject(record, Long.class, bad));
        }
        // Missing counter_transaction_id must abort the insert even on an empty Shipment table.
        denied("42703", () -> runtime.queryForObject(record, Long.class, fields));
        denied("42501", () -> runtime.queryForList("SELECT * FROM dispatch.lock_counter_revision(?,?,?,?,?)",
                transaction, 1L, station, version, ops.accountId()));
        assertEquals(0, owner.queryForObject("""
                SELECT count(*) FROM dispatch.counter_transaction_revision WHERE transaction_id=?
                """, Integer.class, transaction));
    }

    private static void denied(String state, Runnable attempt) {
        var error = assertThrows(DataAccessException.class, attempt::run);
        assertEquals(state, assertInstanceOf(SQLException.class, error.getMostSpecificCause()).getSQLState());
    }
}
