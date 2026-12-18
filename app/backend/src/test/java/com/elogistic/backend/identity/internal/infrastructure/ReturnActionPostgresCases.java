package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated SQL contract. Uses existing Booking and committed V93 designations,
 * not a substitute for Identity duty, physical receipt, or a Return decision. */
final class ReturnActionPostgresCases {
    private static final String CHECK = "orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)";
    private static Flyway isolated(Database db) {
        return Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration",
                        "classpath:return-action-migration").load();
    }

    static void verifyStorage(Database db) throws Exception {
        var flyway = isolated(db);
        flyway.migrate();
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
            try (var r=s.executeQuery("SELECT count(*)=2 AND bool_and(NOT prosecdef AND NOT has_function_privilege(oid,'EXECUTE')) "
                    +"FROM pg_proc WHERE oid IN ('"+CHECK+"'::regprocedure,'orders.guard_shipment_action()'::regprocedure)")) {
                assertTrue(r.next() && r.getBoolean(1));
            }
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(
                    "SELECT orders.require_current_return_action(NULL,NULL,NULL,NULL,NULL)")).getSQLState());
        }
    }

    static void verifySelection(Database db,UUID shipment) throws Exception {
        verifyStorage(db);
        var action=UUID.randomUUID();
        var actor=UUID.randomUUID();
        var revision=UUID.randomUUID();
        try (var connection=db.migrationConnection(); var s=connection.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            connection.setAutoCommit(false);
            // Source the test request from the original receipt, frozen intake and V69.
            String insert="""
                INSERT INTO orders.shipment_action_revision
                    (revision_id,action_id,revision,kind,shipment_id,current_booking_ref,source_ref,source_version,
                     reason_code,decision,origin_kind,origin_ref,origin_version,requester_id,actor_id,
                     original_key,content_digest,audit_id)
                SELECT '%s','%s',1,'RETURN',s.id,r.booking_operation_key,coalesce(s.draft_id,s.organization_preparation_id),
                     s.draft_version,'FAILED_DELIVERY','REQUESTED','DROP_OFF',i.site_id,v.version,
                     coalesce(s.owner_id,s.creator_account_id),coalesce(s.owner_id,s.creator_account_id),
                     gen_random_uuid(),sha256(uuid_send(s.id)),gen_random_uuid()
                FROM orders.pilot_shipment s
                JOIN dispatch.pilot_intake_acceptance i ON i.shipment_id=s.id
                JOIN dispatch.carrier_site_version v ON v.id=i.site_version_id AND v.site_id=i.site_id
                JOIN orders.delivery_restriction_revision r ON r.shipment_id=s.id AND r.revision=1
                WHERE s.id='%s' LIMIT 1
                """.formatted(revision,action,shipment);
            assertEquals(1,s.executeUpdate(insert));
            assertEquals("23514",assertThrows(SQLException.class,connection::commit).getSQLState());
            connection.rollback();
            assertEquals(1,s.executeUpdate(insert));
            String items="""
                INSERT INTO orders.shipment_action_item (revision_id,shipment_id,parcel_id,restriction_revision)
                SELECT '%s',shipment_id,parcel_id,revision FROM orders.delivery_restriction_revision
                WHERE shipment_id='%s' AND revision=1
                """.formatted(revision,shipment);
            assertEquals(2,s.executeUpdate(items));
            var expected="(SELECT jsonb_agg(jsonb_build_object('parcelId',b.parcel_id,'designationId',h.id,"
                    +"'designationVersion',h.revision) ORDER BY b.parcel_id) FROM orders.handback_request_item b "
                    +"JOIN orders.handback_request h ON h.id=b.request_id WHERE b.shipment_id='"+shipment+"')";
            var call="SELECT orders.require_current_return_action('"+actor+"','"+action+"',1,'"+shipment+"',";
            deny(s,call+expected+")");
            connection.commit();
            try (var r=s.executeQuery(call+expected+")")) {
                assertTrue(r.next() && r.getBoolean(1),"committed Orders binding");
            }
            for (String wrong:List.of("NULL","'[]'::jsonb","'{}'::jsonb",expected+"-0",
                    expected+"||"+expected,"jsonb_build_array("+expected+"->1,"+expected+"->0)",
                    "jsonb_set("+expected+",'{1,designationVersion}','2')",
                    "jsonb_set("+expected+",'{0,parcelId}',to_jsonb(gen_random_uuid()))",
                    "jsonb_set("+expected+",'{0,designationId}',to_jsonb(gen_random_uuid()))",
                    "jsonb_set("+expected+",'{0,untrusted}','true')"))
                deny(s,call+wrong+")");
            deny(s,call.replace(",1,",",2,")+expected+")");
            deny(s,call.replace(shipment.toString(),UUID.randomUUID().toString())+expected+")");
            deny(s,call.replace("'"+actor+"'","(SELECT requester_id FROM orders.shipment_action_revision WHERE "
                    +"revision_id='"+revision+"')")+expected+")");
            connection.rollback();
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(items)).getSQLState());
            connection.rollback();
            assertEquals("23514",assertThrows(SQLException.class,()->s.execute(
                    "DELETE FROM orders.shipment_action_revision")).getSQLState());
            connection.rollback();
        }
    }

    private static void deny(Statement s,String query) throws SQLException {
        try (var r=s.executeQuery(query)) {
            assertTrue(r.next());
            assertEquals(Boolean.FALSE,r.getObject(1));
        }
    }
}
