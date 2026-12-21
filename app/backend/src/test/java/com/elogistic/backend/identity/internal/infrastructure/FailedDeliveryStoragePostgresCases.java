package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.util.*;
import java.sql.*;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

final class FailedDeliveryStoragePostgresCases {
    private static final Set<String> TABLES = Set.of("failed_delivery_source","failed_delivery_attempt",
            "failed_delivery_disposition","handback_request","handback_request_item");

    private static Flyway isolated(Database db) {
        return Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration").load();
    }

    static void expiredSuccessor(Database db,boolean upgrade) throws Exception {
        if(upgrade) isolated(db).migrate();
        var f=Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration",
                        "classpath:expired-successor-migration").load();
        var original=upgrade?history(isolated(db)):List.of();
        int applied=f.migrate().migrationsExecuted;
        if(upgrade)assertEquals(1,applied);
        assertEquals(original,history(f).subList(0,original.size()));
        assertEquals("95.26",f.info().current().getVersion().toString());
        f.validate();
        assertEquals(0,f.migrate().migrationsExecuted);
        verifyInstalled(db);
        try(var c=db.runtimeConnection();var s=c.createStatement()){
            try(var rows=s.executeQuery("""
                    SELECT count(*) FILTER (WHERE a.attgenerated='s' AND a.attname='legacy_request_id'),
                           count(*) FILTER (WHERE a.attgenerated='' AND NOT a.attnotnull
                             AND a.attname IN ('expired_approval_id','successor_assignment_id'))
                    FROM pg_attribute a WHERE a.attrelid='orders.handback_request_item'::regclass
                    AND a.atttypid='uuid'::regtype AND NOT a.attisdropped
                    """)){
                assertTrue(rows.next());assertEquals(1,rows.getInt(1));assertEquals(2,rows.getInt(2));
            }
            try(var rows=s.executeQuery("""
                    SELECT count(*) FILTER (WHERE conrelid='orders.handback_request_item'::regclass
                        AND confrelid='orders.failed_delivery_disposition'::regclass),
                           count(*) FILTER (WHERE conrelid='orders.failed_delivery_disposition'::regclass
                        AND confrelid='orders.handback_request_item'::regclass AND condeferred)
                    FROM pg_constraint WHERE contype='f' AND convalidated
                    """)){
                assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertEquals(1,rows.getInt(2));
            }
        }
    }

    static void verify(PostgreSQLContainer container, Database db) throws Exception {
        var upgraded = upgrade(db);
        var fresh = PostgresTestcontainersSupport.database(container);
        var flyway = isolated(fresh);
        flyway.migrate();
        verifyInstalled(fresh);
        assertEquals(upgraded, history(flyway));
        assertTrue(flyway.validateWithResult().validationSuccessful);
        assertEquals(0, flyway.migrate().migrationsExecuted);
        ReturnActionPostgresCases.verifyStorage(db);
        ReturnActionPostgresCases.verifyStorage(PostgresTestcontainersSupport.database(container));
        ReturnRecipientPostgresCases.storage(db);
        ReturnRecipientPostgresCases.storage(PostgresTestcontainersSupport.database(container));
        returnLeg(db,true);
        returnLeg(PostgresTestcontainersSupport.database(container),false);
    }

    private static void returnLeg(Database db, boolean upgrade) throws Exception {
        var schema=Flyway.configure().configuration(db.flyway("latest").getConfiguration())
                .locations("classpath:db/migration","classpath:failed-delivery-migration",
                        "classpath:return-action-migration","classpath:return-decision-migration",
                        "classpath:cancellation-migration","classpath:return-recipient-migration",
                        "classpath:return-planning-migration").load();
        if (upgrade) assertEquals("95.22",schema.info().current().getVersion().toString());
        var previous=history(schema);
        int applied=schema.migrate().migrationsExecuted;
        if (upgrade) assertEquals(1,applied);
        assertEquals(previous,history(schema).subList(0,previous.size()));
        assertEquals("95.23",schema.info().current().getVersion().toString());
        schema.validate();
        assertEquals(0,schema.migrate().migrationsExecuted);
        String signature="orders.require_current_return_leg(uuid,bigint,uuid,uuid,jsonb,jsonb)";
        String absent="SELECT orders.require_current_return_leg(NULL,NULL,NULL,NULL,NULL,NULL)";
        try (var c=db.runtimeConnection(); var s=c.createStatement()) {
            try (var r=s.executeQuery("""
                    SELECT NOT prosecdef AND prorettype='boolean'::regtype
                        AND proconfig=ARRAY['search_path=pg_catalog']::text[]
                        AND proowner=(SELECT nspowner FROM pg_namespace WHERE nspname='orders')
                        AND NOT pg_has_role(proowner,'MEMBER') AND NOT has_function_privilege(oid,'EXECUTE')
                        AND NOT EXISTS(SELECT FROM aclexplode(coalesce(proacl,acldefault('f',proowner))) a
                                       WHERE a.grantee<>proowner)
                    FROM pg_proc WHERE oid='%s'::regprocedure
                    """.formatted(signature))) { assertTrue(r.next() && r.getBoolean(1)); }
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute(absent)).getSQLState());
        }
        // No invented APPROVED action. Only the joined handback driver may supply the positive proof.
        try (var c=db.migrationConnection(); var s=c.createStatement()) {
            c.setAutoCommit(false);
            s.execute("SET LOCAL ROLE "+db.owner());
            try (var r=s.executeQuery(absent)) { assertTrue(r.next() && Boolean.FALSE.equals(r.getObject(1))); }
            try (var r=s.executeQuery("""
                    WITH leg AS (SELECT jsonb_build_object(
                        'datasetVersion','TEST','originAreaCode','A2','destinationAreaCode','A1',
                        'originSiteId',gen_random_uuid(),'originSiteVersion',1,'destinationSiteId',gen_random_uuid(),
                        'destinationSiteVersion',1,'destinationCode','TEST-A1','serviceCode','TEST',
                        'effectiveFrom',clock_timestamp(),'effectiveTo',NULL,'linkId',gen_random_uuid(),'linkVersion',1) AS route)
                    SELECT orders.require_current_return_leg(gen_random_uuid(),2,gen_random_uuid(),gen_random_uuid(),
                            '[{},{}]'::jsonb, v) FROM leg CROSS JOIN LATERAL
                        (VALUES(route),(route-'serviceCode'),(route||'{"extra":true}'),
                               (jsonb_set(route,'{originSiteVersion}','null')),('null'::jsonb)) cases(v)
                    """)) {
                int cases=0;
                while(r.next()) { assertEquals(Boolean.FALSE,r.getObject(1)); cases++; }
                assertEquals(5,cases);
            }
            c.rollback();
        }
    }

    private static List<String> history(Flyway f) {
        return Arrays.stream(f.info().applied()).map(x -> x.getVersion()+":"+x.getChecksum()).toList();
    }

    static List<String> upgrade(Database db) throws Exception {
        var before = history(db.flyway("latest"));
        var f = isolated(db);
        Map<String,String> inventory;
        try(var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            inventory = CourierCompletionStoragePostgresCases.inventory(c);
            assertEquals(1, f.migrate().migrationsExecuted);
            var after = CourierCompletionStoragePostgresCases.inventory(c);
            inventory.forEach((key,value) -> assertEquals(value,after.get(key),key));
            var added = new HashSet<>(after.keySet());
            added.removeAll(inventory.keySet());
            var expected = new HashSet<String>();
            try (var rows=s.executeQuery("""
                    SELECT 'r:'||t.oid FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace
                      WHERE n.nspname='orders' AND t.relkind='r'
                        AND t.relname IN ('failed_delivery_source','failed_delivery_attempt','failed_delivery_disposition',
                                          'handback_request','handback_request_item')
                    UNION ALL SELECT 'r:'||i.indexrelid FROM pg_index i JOIN pg_class t ON t.oid=i.indrelid
                      WHERE t.relnamespace='orders'::regnamespace
                        AND t.relname IN ('failed_delivery_source','failed_delivery_attempt','failed_delivery_disposition',
                                          'handback_request','handback_request_item')
                    UNION ALL SELECT 'f:'||'orders.guard_failed_delivery_metadata()'::regprocedure::oid
                    """)) {
                while (rows.next()) expected.add(rows.getString(1));
            }
            assertEquals(expected,added,"only five tables, their indexes and the invoker function");
        }
        var applied = history(f);
        assertEquals(before,applied.subList(0,before.size()));
        assertTrue(applied.getLast().startsWith("93:"));
        verifyInstalled(db);
        return applied;
    }

    private static void verifyInstalled(Database db) throws Exception {
        try(var c=db.runtimeConnection(); var s=c.createStatement()) {
            assertEquals(18,c.getMetaData().getDatabaseMajorVersion());
            for(String name:TABLES) {
                String rel="orders."+name;
                try(var r=s.executeQuery("SELECT relowner=nspowner AND NOT pg_has_role(relowner,'MEMBER') "
                        +"AND NOT rolcanlogin AND NOT EXISTS(SELECT FROM aclexplode(relacl) a WHERE "
                        +"a.grantee NOT IN (relowner,current_user::regrole) OR a.is_grantable) "
                        +"FROM pg_class c JOIN pg_namespace n ON c.relnamespace=n.oid JOIN pg_roles o ON o.oid=c.relowner "
                        +"WHERE c.oid='"+rel+"'::regclass")) {
                    assertTrue(r.next() && r.getBoolean(1),rel);
                }
                for(String p:List.of("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER","MAINTAIN")) {
                    try(var r=s.executeQuery("SELECT has_table_privilege('"+rel+"','"+p+"'),"
                            +"has_table_privilege('"+rel+"','"+p+" WITH GRANT OPTION')")) {
                        assertTrue(r.next());
                        assertEquals(Set.of("SELECT","INSERT").contains(p),r.getBoolean(1),p);
                        assertFalse(r.getBoolean(2),p);
                    }
                }
                try(var r=s.executeQuery("SELECT count(*) FROM "+rel)) {assertTrue(r.next());assertEquals(0,r.getInt(1));}
                for(String command:List.of("UPDATE "+rel+" SET shipment_id=shipment_id".replace("shipment_id",
                        name.equals("failed_delivery_disposition")?"id":"shipment_id"),"DELETE FROM "+rel,"TRUNCATE "+rel)) {
                    assertEquals("42501",assertThrows(SQLException.class,()->s.execute(command)).getSQLState());
                }
            }
            try(var r=s.executeQuery("SELECT NOT prosecdef AND NOT has_function_privilege(oid,'EXECUTE') "
                    +"FROM pg_proc WHERE oid='orders.guard_failed_delivery_metadata()'::regprocedure")) {
                assertTrue(r.next() && r.getBoolean(1));
            }
        }
        try(var c=db.migrationConnection(); var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());
            for(String table:TABLES) {
                assertEquals("23514",assertThrows(SQLException.class,()->s.execute("DELETE FROM orders."+table)).getSQLState());
            }
        }
    }
}
