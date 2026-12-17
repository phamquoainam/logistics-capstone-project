package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

final class PickupRevisionSchemaPostgresCases {
    private PickupRevisionSchemaPostgresCases() {}

    static void verify(PostgreSQLContainer pg) throws Exception {
        for (boolean upgrade : List.of(true, false)) {
            var db = PostgresTestcontainersSupport.database(pg);
            UUID realm = UUID.randomUUID();
            String oldGrants = null;
            if (upgrade) {
                db.flyway("87", realm).migrate();
                oldGrants = binding(db);
            }
            var flyway = db.flyway("88", realm);
            assertEquals(upgrade ? 1 : ReviewedMigrationBaseline.VERSIONS.indexOf("88") + 1,
                    flyway.migrate().migrationsExecuted);
            assertEquals(0, flyway.migrate().migrationsExecuted);
            if (upgrade) assertEquals(oldGrants, binding(db));
            var runtimeSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                    db.url(), db.runtime(), db.runtimePassword());
            com.elogistic.backend.orders.PickupReadPostgresCases.missingSource(runtimeSource);
            com.elogistic.backend.merchant.PickupOfferPostgresCases.missingSlot(runtimeSource);
            try (var runtime = db.runtimeConnection()) {
                verifyPrivileges(runtime, "merchant.pickup_slot_revision", false);
                verifyPrivileges(runtime, "orders.pickup_request_revision", true);
                assertEquals("1", scalar(runtime, """
                        SELECT count(*) FROM pg_constraint
                        WHERE conrelid='orders.pickup_request_revision'::regclass AND contype='u'
                          AND NOT condeferrable AND convalidated
                          AND pg_get_constraintdef(oid) =
                              'UNIQUE (request_id, revision, shipment_id, station_id, station_version)'
                        """));
                assertEquals("false", scalar(runtime, """
                        SELECT has_table_privilege('merchant.network_coverage_version','SELECT,REFERENCES')::text
                        """));
                assertEquals("0", scalar(runtime, """
                        SELECT count(*) FROM pg_proc WHERE oid IN (
                        'orders.guard_pickup_revision()'::regprocedure,
                        'orders.require_pickup_booking()'::regprocedure,
                        'pricing.guard_pickup_selection()'::regprocedure)
                        AND (prosecdef OR has_function_privilege(oid,'EXECUTE'))
                        """));
                assertEquals("0", scalar(runtime, """
                        SELECT count(*) FROM pricing.pilot_quote WHERE pickup_selection IS NOT NULL
                        """));
                assertEquals("false", scalar(runtime, """
                        SELECT has_column_privilege('pricing.pilot_quote','pickup_selection','UPDATE')::text
                        """));
                try (var statement = runtime.createStatement()) {
                    denied(statement, "INSERT INTO merchant.pickup_slot_revision DEFAULT VALUES");
                    var invalid = assertThrows(SQLException.class, () -> statement.execute("""
                        INSERT INTO orders.pickup_request_revision(request_id,revision,operation)
                        VALUES (gen_random_uuid(),1,'BOOK')
                        """));
                    assertEquals("23514", invalid.getSQLState());
                    assertTrue(invalid.getMessage().contains("PICKUP_BINDING_REQUIRED"));
                    var missing = assertThrows(SQLException.class, () -> statement.execute("""
                        INSERT INTO pricing.pilot_quote(pickup_selection) VALUES ('{}')
                        """));
                    assertEquals("23514", missing.getSQLState());
                    assertTrue(missing.getMessage().contains("PICKUP_SELECTION_MISMATCH"));
                }
            }
        }
    }

    private static String binding(Database db) throws SQLException {
        try (var c = db.runtimeConnection()) {
            return scalar(c, """
                SELECT md5(string_agg(fact, ',' ORDER BY fact)) FROM (
                  SELECT oid::text || ':' || relowner || ':' || coalesce(relacl::text,'') AS fact
                    FROM pg_class WHERE oid IN ('pricing.pilot_quote'::regclass,
                     'orders.pilot_shipment'::regclass,'merchant.network_coverage_version'::regclass)
                  UNION ALL SELECT oid::text || ':' || proowner || ':' || coalesce(proacl::text,'')
                    FROM pg_proc WHERE oid='orders.check_business_booking()'::regprocedure
                ) facts
                """);
        }
    }

    private static void verifyPrivileges(Connection c, String table, boolean insert) throws SQLException {
        assertEquals("0", scalar(c, "SELECT count(*) FROM " + table));
        assertEquals("true", scalar(c, "SELECT has_table_privilege('" + table + "','SELECT')::text"));
        assertEquals(Boolean.toString(insert), scalar(c, "SELECT has_table_privilege('" + table + "','INSERT')::text"));
        assertEquals("false", scalar(c, """
            SELECT (relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)
                OR has_table_privilege(oid,'DELETE,TRUNCATE,REFERENCES,TRIGGER,SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')
                OR has_any_column_privilege(oid,'UPDATE,REFERENCES')
                OR EXISTS (SELECT FROM aclexplode(relacl) a WHERE a.grantee=0 OR a.is_grantable))::text
            FROM pg_class WHERE oid='%s'::regclass
            """.formatted(table)));
        try (var statement = c.createStatement()) {
            denied(statement, "UPDATE " + table + " SET revision=2");
            denied(statement, "DELETE FROM " + table);
            denied(statement, "TRUNCATE " + table + " CASCADE");
        }
    }

    private static void denied(java.sql.Statement statement, String query) {
        assertEquals("42501", assertThrows(SQLException.class, () -> statement.execute(query)).getSQLState());
    }

    private static String scalar(Connection c, String sql) throws SQLException {
        try (var statement=c.createStatement(); var result=statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getString(1);
        }
    }
}
