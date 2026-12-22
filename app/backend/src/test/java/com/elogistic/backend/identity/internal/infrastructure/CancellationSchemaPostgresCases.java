package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.SQLException;
import java.util.List;
import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assertions.*;

/** D-only reuse of the reviewed five TEST migrations and ACL checks from65d2edc7.
 * No business facts, account/grant creation, shared-target or Main migration activation. */
final class CancellationSchemaPostgresCases {
    private static final String CHECK = "orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)";
    private static final String ROUTE = "orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)";
    static void verifyStorage(Database db) throws Exception {
        var baseline=db.flyway("latest");
        var locations=List.of("classpath:db/migration","classpath:failed-delivery-migration",
                "classpath:return-action-migration","classpath:return-decision-migration",
                "classpath:cancellation-migration");
        var flyway=Flyway.configure().configuration(baseline.getConfiguration())
                .locations(locations.toArray(String[]::new)).load();
        flyway.migrate();
        assertEquals("95.21",flyway.info().current().getVersion().getVersion());
        assertTrue(flyway.validateWithResult().validationSuccessful);
        assertEquals(0,flyway.migrate().migrationsExecuted);
        try (var connection=db.runtimeConnection(); var s=connection.createStatement()) {
            for (String table:List.of("orders.shipment_action_revision","orders.shipment_action_item")) {
                try (var r=s.executeQuery("""
                        SELECT has_table_privilege('%1$s','SELECT') AND has_table_privilege('%1$s','INSERT')
                        AND NOT has_table_privilege('%1$s','DELETE,UPDATE,TRUNCATE,REFERENCES,TRIGGER,SELECT WITH GRANT OPTION,INSERT WITH GRANT OPTION')
                        AND NOT has_any_column_privilege('%1$s','UPDATE,REFERENCES')
                        AND NOT pg_has_role(relowner,'MEMBER')
                        AND NOT EXISTS (SELECT FROM aclexplode(coalesce(relacl,acldefault('r',relowner))) WHERE grantee=0)
                        FROM pg_class WHERE oid='%1$s'::regclass
                        """.formatted(table))) {
                    assertTrue(r.next() && r.getBoolean(1));
                }
                for (String command:List.of("DELETE FROM ","TRUNCATE ","UPDATE ")) {
                    String sql=command+table+(command.equals("UPDATE ")?" SET shipment_id=shipment_id":"");
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(sql)).getSQLState());
                }
            }
            try (var r=s.executeQuery("SELECT count(*)=3 AND bool_and(NOT prosecdef AND NOT has_function_privilege(oid,'EXECUTE') "
                    +"AND proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders') "
                    +"AND NOT EXISTS (SELECT FROM aclexplode(coalesce(proacl,acldefault('f',proowner))) grant_row "
                    +"WHERE grant_row.grantee<>proowner)) FROM pg_proc WHERE oid IN ('"+CHECK+"'::regprocedure,'"
                    +ROUTE+"'::regprocedure,'orders.guard_shipment_action()'::regprocedure)")) {
                assertTrue(r.next() && r.getBoolean(1));
            }
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                    "SELECT orders.require_current_return_routing(NULL,NULL,NULL,NULL,NULL)")).getSQLState());
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                    "SELECT orders.require_current_return_action(NULL,NULL,NULL,NULL,NULL)")).getSQLState());
        }
    }
}
