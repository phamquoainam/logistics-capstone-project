package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentitySessionCommands;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated V98 boundary before and after Orders V98.1. No customer inputs, signed MAC or Booking in this case. */
final class CounterRevisionPostgresCases {
    // Exercise rollback at the exact grant boundary, before the migration can explicitly revoke CREATE.
    static void rollbackTemporaryCreate(com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database db)
            throws Exception {
        String sql;
        try(var script=java.util.Objects.requireNonNull(CounterRevisionPostgresCases.class.getResourceAsStream(
                "/counter-duty-migration/V114__station_counter_payment_duty.sql"))) {
            sql=new String(script.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8)
                    .replace("${runtimeRole}", db.runtime());
        }
        String grant="GRANT CREATE ON SCHEMA dispatch TO dispatch_network_writer;";
        int boundary=sql.indexOf(grant);
        assertTrue(boundary>0 && boundary==sql.lastIndexOf(grant));
        try(var connection=db.migrationConnection();var statement=connection.createStatement()) {
            statement.execute("SET ROLE "+db.owner());
            var jdbc=new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection,true));
            String capability="SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')";
            String catalogue="""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint
                     WHERE conrelid='dispatch.operational_site_assignment'::regclass
                       AND conname='operational_site_assignment_permission_check'
                    """;
            var before=jdbc.queryForObject(catalogue,String.class);
            assertFalse(before.contains("FREIGHT_PAYMENT_RECORD"));
            assertFalse(jdbc.queryForObject(capability,Boolean.class));
            connection.setAutoCommit(false);
            try {
                statement.execute(sql.substring(0,boundary+grant.length()));
                assertTrue(jdbc.queryForObject(capability,Boolean.class));
                assertTrue(jdbc.queryForObject(catalogue,String.class).contains("FREIGHT_PAYMENT_RECORD"));
            } finally {
                connection.rollback();
            }
            assertFalse(jdbc.queryForObject(capability,Boolean.class));
            assertEquals(before,jdbc.queryForObject(catalogue,String.class));
            connection.rollback();
        }
    }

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

    static void sessionBinding(JdbcTemplate runtime, IdentitySessionCommands.AccessGrant ops,
                               UUID site, long version) {
        var tx = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(runtime.getDataSource()));
        for (String mode : java.util.List.of("missing", "valid", "cleared", "wrong_session", "wrong_version")) {
            var failure = assertThrows(DataAccessException.class, () -> tx.execute(status -> {
                if (!mode.equals("missing") && !mode.equals("cleared")) {
                    runtime.queryForMap("""
                            SELECT set_config('argopost.counter_ops_session',?,true) AS session_binding,
                                   set_config('argopost.counter_ops_auth',?,true) AS version_binding
                            """, mode.equals("wrong_session") ? UUID.randomUUID().toString() : ops.sessionId().toString(),
                            Long.toString(ops.authVersion() + (mode.equals("wrong_version") ? 1 : 0)));
                }
                return runtime.queryForList("SELECT * FROM dispatch.lock_counter_revision(?,?,?,?,?)",
                        UUID.randomUUID(), 1L, site, version, ops.accountId());
            }));
            var sql = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
            assertEquals("42501", sql.getSQLState());
            assertTrue(sql.getMessage().contains(mode.equals("valid") ? "COUNTER_REVISION_REQUIRED" : "COUNTER_ADMISSION_REQUIRED"));
        }
    }

    // Database-only contract. Fingerprints are opaque test values, not customer data.
    static void afterOrders(JdbcTemplate runtime, IdentitySessionCommands.AccessGrant ops,
                            UUID site, long version, UUID versionId, Runnable revokeIntake) throws SQLException {
        var transaction = UUID.randomUUID();
        String record = "SELECT dispatch.record_counter_revision(?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        Object[] fields = {ops.accountId(), ops.sessionId(), ops.authVersion(), transaction, 0L, site, version,
                versionId, true, true, "test", new byte[32], UUID.randomUUID(), new byte[32]};
        String read = "SELECT * FROM dispatch.lock_counter_revision(?,?,?,?,?)";
        Object[] key = {transaction, 1L, site, version, ops.accountId()};
        try (var connection = runtime.getDataSource().getConnection()) {
            var db = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(connection, true));
            connection.setAutoCommit(false);
            try {
                assertEquals(1L, db.queryForObject(record, Long.class, fields));
                assertEquals(1, db.queryForList(read, key).size());
                connection.commit();
                assertUnbound(db);
                assertEquals(1L, db.queryForObject(record, Long.class, fields));
                connection.commit();
                denied("42501", () -> db.queryForList(read, key));
                connection.rollback();
                bind(db, ops);
                assertEquals(1, db.queryForList(read, key).size());
                connection.rollback();
                assertUnbound(db);
                var changed = fields.clone();
                changed[13] = new byte[32];
                ((byte[])changed[13])[0] = 1;
                denied("23505", () -> db.queryForObject(record, Long.class, changed));
                connection.rollback();
                revokeIntake.run();
                bind(db, ops);
                denied("42501", () -> db.queryForList(read, key));
                connection.rollback();
                denied("42501", () -> db.queryForObject(record, Long.class, fields));
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
    }

    private static void bind(JdbcTemplate db, IdentitySessionCommands.AccessGrant ops) {
        db.queryForMap("""
                SELECT set_config('argopost.counter_ops_session',?,true) AS session_binding,
                       set_config('argopost.counter_ops_auth',?,true) AS version_binding
                """, ops.sessionId().toString(), Long.toString(ops.authVersion()));
    }

    private static void assertUnbound(JdbcTemplate db) {
        assertTrue(db.queryForObject("""
                SELECT nullif(current_setting('argopost.counter_ops_session',true),'') IS NULL
                   AND nullif(current_setting('argopost.counter_ops_auth',true),'') IS NULL
                """, Boolean.class));
    }

    private static void denied(String state, Runnable attempt) {
        var error = assertThrows(DataAccessException.class, attempt::run);
        assertEquals(state, assertInstanceOf(SQLException.class, error.getMostSpecificCause()).getSQLState());
    }
}
