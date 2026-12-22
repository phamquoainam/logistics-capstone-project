package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.internal.application.PickupCommandHistory;
import com.elogistic.backend.orders.internal.infrastructure.PilotLabelRenderer;
import com.elogistic.backend.testsupport.OwnedTestDatabase;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

final class PickupStoragePostgresCases {
    private PickupStoragePostgresCases() {}

    static void verify(PostgreSQLContainer pg) throws Exception {
        for (boolean upgrade : List.of(true, false)) {
            var db = PostgresTestcontainersSupport.database(pg);
            try {
                var realm = UUID.randomUUID();
                String before = null;
                if (upgrade) {
                    db.flyway("88", realm).migrate();
                    try (var runtime = db.runtimeConnection()) { before = legacy(runtime); }
                }
                var flyway = db.flyway("89", realm);
                assertEquals(upgrade ? 1 : ReviewedMigrationBaseline.VERSIONS.indexOf("89") + 1,
                        flyway.migrate().migrationsExecuted);
                assertEquals(0, flyway.migrate().migrationsExecuted);
                try (var runtime = db.runtimeConnection()) {
                    if (upgrade) assertEquals(before, legacy(runtime));
                    verifySchema(runtime);
                    denyUnboundInput(runtime);
                }
            } finally {
                OwnedTestDatabase.release(db);
            }
        }
    }

    private static String legacy(Connection c) throws SQLException {
        return scalar(c, """
            SELECT md5(string_agg(fact, ',' ORDER BY fact)) FROM (
                SELECT oid::text || ':' || relowner || ':' || coalesce(relacl::text,'') AS fact
                  FROM pg_class WHERE oid IN ('dispatch.pilot_custody'::regclass,
                    'dispatch.pilot_intake_scan'::regclass,'dispatch.pilot_intake_acceptance'::regclass,
                    'orders.pickup_request_revision'::regclass)
                UNION ALL SELECT oid::text || ':' || proowner || ':' || coalesce(proacl::text,'')
                  FROM pg_proc WHERE oid='dispatch.guard_linehaul_current_holder()'::regprocedure
                UNION ALL SELECT pg_get_constraintdef(oid) FROM pg_constraint
                  WHERE conrelid='dispatch.pilot_custody'::regclass AND contype='f'
                    AND confrelid IN ('dispatch.pilot_intake_scan'::regclass,'dispatch.pilot_intake_acceptance'::regclass)
            ) facts
            """);
    }

    private static void verifySchema(Connection c) throws SQLException {
        for (var table : List.of("pickup_assignment", "pickup_assignment_item", "pickup_attempt", "pickup_attempt_item")) {
            assertEquals("0", scalar(c, "SELECT count(*) FROM dispatch." + table));
            assertEquals("true", scalar(c, """
                SELECT (has_table_privilege(oid,'SELECT') AND has_table_privilege(oid,'INSERT')
                    AND NOT has_table_privilege(oid,'DELETE,TRUNCATE,REFERENCES,TRIGGER')
                    AND NOT has_any_column_privilege(oid,'UPDATE,REFERENCES')
                    AND NOT EXISTS (SELECT FROM aclexplode(relacl) a WHERE a.grantee=0 OR a.is_grantable)
                    AND relowner<>(SELECT oid FROM pg_roles WHERE rolname=current_user))::text
                  FROM pg_class WHERE oid='dispatch.%s'::regclass
                """.formatted(table)));
            denied(c, "DELETE FROM dispatch." + table, "42501", null);
        }
        assertEquals("0", scalar(c, """
            SELECT count(*) FROM pg_proc WHERE oid IN ('dispatch.guard_pickup_write()'::regprocedure,
                'dispatch.require_pickup_load()'::regprocedure)
                AND (prosecdef OR has_function_privilege(oid,'EXECUTE'))
            """));
        assertEquals("2", scalar(c, """
            SELECT count(*) FROM pg_constraint WHERE conrelid='dispatch.pickup_attempt_item'::regclass
              AND contype='u' AND convalidated AND NOT condeferrable AND pg_get_constraintdef(oid) IN
              ('UNIQUE (proof_id, parcel_id)','UNIQUE (proof_id, parcel_id, shipment_id, assignment_id, assignment_version)')
            """));
        assertEquals("1", scalar(c, """
            SELECT count(*) FROM pg_constraint WHERE conrelid='dispatch.pickup_assignment'::regclass
              AND confrelid='orders.pickup_request_revision'::regclass AND contype='f' AND convalidated
              AND cardinality(conkey)=5
            """));
        assertEquals("2", scalar(c, """
            SELECT count(*) FROM pg_trigger WHERE tgname IN ('pickup_assignment_complete','pickup_attempt_complete')
              AND tgdeferrable AND tginitdeferred AND tgenabled='O'
            """));
    }

    private static void denyUnboundInput(Connection c) throws SQLException {
        denied(c, "INSERT INTO dispatch.pickup_assignment(request_id) VALUES(gen_random_uuid())",
                "23514", "PICKUP_REQUEST_UNAVAILABLE");
        denied(c, "INSERT INTO dispatch.pickup_assignment_item DEFAULT VALUES",
                "23514", "PICKUP_ASSIGNMENT_ITEM_CLOSED");
        denied(c, "INSERT INTO dispatch.pickup_attempt DEFAULT VALUES", "23514", "PICKUP_REQUEST_REQUIRED");
        var parcel = UUID.randomUUID();
        var digest = PickupCommandHistory.labelHash(PilotLabelRenderer.barcode(parcel));
        // The owning renderer's correct digest still needs a real parent action. A swapped one fails earlier.
        var item = "INSERT INTO dispatch.pickup_attempt_item(parcel_id,label_sha256) VALUES('%s','%s')";
        denied(c, item.formatted(parcel, digest), "23514", "PICKUP_SCAN_BINDING_REQUIRED");
        denied(c, item.formatted(UUID.randomUUID(), digest), "23514", "PICKUP_LABEL_MISMATCH");
        denied(c, "INSERT INTO dispatch.pilot_custody(pickup_proof_id) VALUES(gen_random_uuid())",
                "23514", "PICKUP_PROOF_REQUIRED");
        denied(c, "INSERT INTO dispatch.pilot_custody(pickup_scan_id) VALUES(gen_random_uuid())",
                "23514", "PICKUP_CANNOT_USE_INTAKE");
        denied(c, "INSERT INTO dispatch.pilot_custody(acceptance_id,pickup_proof_id) VALUES(gen_random_uuid(),gen_random_uuid())",
                "23514", "PICKUP_PROOF_REQUIRED");
        denied(c, "INSERT INTO dispatch.pilot_custody(current_holder_kind) VALUES('COURIER')",
                "23514", "INITIAL_CUSTODY_PROJECTION_REQUIRED");
        assertEquals("0", scalar(c, "SELECT count(*) FROM dispatch.pilot_custody"));
    }

    private static String scalar(Connection c, String query) throws SQLException {
        try (var statement = c.createStatement(); var result = statement.executeQuery(query)) {
            assertTrue(result.next());
            return result.getString(1);
        }
    }

    private static void denied(Connection c, String query, String state, String reason) throws SQLException {
        try (var statement = c.createStatement()) {
            var error = assertThrows(SQLException.class, () -> statement.execute(query));
            assertEquals(state, error.getSQLState());
            if (reason != null) assertTrue(error.getMessage().contains(reason), reason);
        }
    }
}
