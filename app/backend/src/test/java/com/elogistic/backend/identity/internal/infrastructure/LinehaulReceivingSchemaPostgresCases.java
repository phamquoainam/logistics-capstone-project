package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Schema/ACL acceptance only; no physical Driver/receiver proof is fabricated. */
final class LinehaulReceivingSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    LinehaulReceivingSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static Map<String,String> functions(Connection c)throws Exception {
        var result=new TreeMap<String,String>();
        try(var s=c.createStatement();var r=s.executeQuery("SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'')||':'||p.prosecdef FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch','orders','merchant','pricing','finance','routing','warehouse','notification')")){
            while(r.next())result.put(r.getString(1),r.getString(2));
        }return result;
    }
    private static String value(Connection c,String sql)throws Exception {
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
    }
    private static Flyway candidate(PostgresTestcontainersSupport.Database db){return db.flyway("65");}
    static void install(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        var migration=db.flyway("65",realm);assertEquals(1,migration.migrate().migrationsExecuted);migration.validate();
    }
    static void installOriginRead66(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        var before=physicalFacts(db);var complete=receivingFacts(db);var history=Arrays.stream(db.flyway("65",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> oldFunctions;String roles,members;
        try(var c=db.runtimeConnection()){
            oldFunctions=functions(c);roles=value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r");
            members=value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r");
        }
        assertEquals(1,db.flyway("66",realm).migrate().migrationsExecuted);db.flyway("66",realm).validate();assertEquals(0,db.flyway("66",realm).migrate().migrationsExecuted);
        assertEquals(before,physicalFacts(db));assertEquals(complete,receivingFacts(db));assertEquals(history,Arrays.stream(db.flyway("66",realm).info().applied()).limit(62).map(m->m.getVersion()+":"+m.getChecksum()).toList());assertEquals(200,ownedTables(db));
        try(var c=db.runtimeConnection()){
            var after=functions(c);for(var e:oldFunctions.entrySet())assertEquals(e.getValue(),after.remove(e.getKey()),e.getKey());assertEquals(1,after.size());
            assertEquals(roles,value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r"));
            assertEquals(members,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r"));
            try(var q=c.prepareStatement("SELECT p.oid::text,p.proowner=n.nspowner,NOT p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],has_function_privilege(current_user,p.oid,'EXECUTE'),NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid='dispatch.linehaul_handover_origin_source(uuid,text)'::regprocedure");var r=q.executeQuery()){
                assertTrue(r.next());assertTrue(after.containsKey(r.getString(1)));for(int n:List.of(2,3,4,6))assertTrue(r.getBoolean(n));assertFalse(r.getBoolean(5));
            }
        }
    }
    private static Map<String,String> receivingFacts(PostgresTestcontainersSupport.Database db)throws Exception{
        var result=new TreeMap<String,String>();
        try(var c=db.migrationConnection();var role=c.createStatement()){
            role.execute("SET ROLE "+db.owner());
            for(String table:List.of("custody_movement","linehaul_shipment_occurrence","linehaul_transport_event","linehaul_receiving_scan","linehaul_receiving_receipt","linehaul_receiving_item","linehaul_receiving_discrepancy"))
                result.put(table,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM dispatch."+table+" t"));
        }return result;
    }
    static void installNextLeg67(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        var before=physicalFacts(db);var complete=receivingFacts(db);
        var history=Arrays.stream(db.flyway("66",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> oldFunctions;String roles,members,schemaAcl;
        try(var c=db.runtimeConnection()){
            oldFunctions=functions(c);roles=value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r");
            members=value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r");
            schemaAcl=value(c,"SELECT coalesce(nspacl::text,'') FROM pg_namespace WHERE nspname='dispatch'");
            assertEquals("false",value(c,"SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')::text"));
        }
        assertEquals(1,db.flyway("67",realm).migrate().migrationsExecuted);db.flyway("67",realm).validate();assertEquals(0,db.flyway("67",realm).migrate().migrationsExecuted);
        assertEquals(before,physicalFacts(db));assertEquals(complete,receivingFacts(db));assertEquals(200,ownedTables(db));
        assertEquals(history,Arrays.stream(db.flyway("67",realm).info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            var after=functions(c);for(var e:oldFunctions.entrySet())assertEquals(e.getValue(),after.remove(e.getKey()),e.getKey());assertEquals(1,after.size());
            try(var q=c.prepareStatement("SELECT p.oid::text,p.proowner=n.nspowner,NOT p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],has_function_privilege(current_user,p.oid,'EXECUTE'),NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid='dispatch.guard_physical_carrier_site_link()'::regprocedure");var r=q.executeQuery()){
                assertTrue(r.next());assertTrue(after.containsKey(r.getString(1)));for(int n:List.of(2,3,4,6))assertTrue(r.getBoolean(n));assertFalse(r.getBoolean(5));
            }
            assertEquals("true",value(c,"SELECT (tgfoid='dispatch.guard_physical_carrier_site_link()'::regprocedure AND tgenabled='O' AND NOT tgdeferrable AND NOT tgisinternal AND tgtype=31)::text FROM pg_trigger WHERE tgrelid='dispatch.carrier_site_link'::regclass AND tgname='carrier_site_link'"));
            assertEquals(roles,value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r"));
            assertEquals(members,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r"));
            assertEquals(schemaAcl,value(c,"SELECT coalesce(nspacl::text,'') FROM pg_namespace WHERE nspname='dispatch'"));
            assertEquals("false",value(c,"SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')::text"));
        }
    }
    static void installCurrentLeg68(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        var before=physicalFacts(db);var complete=receivingFacts(db);
        var history=Arrays.stream(db.flyway("67",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> oldFunctions;String roles,members,schemaAcl;
        try(var c=db.runtimeConnection()){
            oldFunctions=functions(c);roles=value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r");
            members=value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r");
            schemaAcl=value(c,"SELECT coalesce(nspacl::text,'') FROM pg_namespace WHERE nspname='dispatch'");
            assertEquals("false",value(c,"SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')::text"));
        }
        assertEquals(1,db.flyway("68",realm).migrate().migrationsExecuted);db.flyway("68",realm).validate();assertEquals(0,db.flyway("68",realm).migrate().migrationsExecuted);
        assertEquals(before,physicalFacts(db));assertEquals(complete,receivingFacts(db));assertEquals(200,ownedTables(db));
        assertEquals(history,Arrays.stream(db.flyway("68",realm).info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            assertEquals(oldFunctions,functions(c));
            assertEquals(roles,value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r"));
            assertEquals(members,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r"));
            assertEquals(schemaAcl,value(c,"SELECT coalesce(nspacl::text,'') FROM pg_namespace WHERE nspname='dispatch'"));
            assertEquals("false",value(c,"SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')::text"));
        }
    }
    /** Real V64 handover cohort, not empty tables or SQL-created physical facts. */
    static void installAfterPhysicalHandover(PostgresTestcontainersSupport.Database db,UUID realm,javax.sql.DataSource source)throws Exception{
        var tx=new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        var reader=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST");
        var beforeFeed=tx.execute(s->reader.read(0,50));assertEquals(1,beforeFeed.items().size());
        var history=Arrays.stream(db.flyway("64",realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();assertEquals(61,history.size());
        var before=physicalFacts(db);
        try(var c=db.migrationConnection();var role=c.createStatement()){
            role.execute("SET ROLE "+db.owner());
            assertEquals("1",value(c,"SELECT count(*) FROM dispatch.linehaul_trip WHERE state='HANDOVER_CONFIRMED'"));
            assertEquals("2",value(c,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND current_site_code IS NULL AND current_movement_id IS NOT NULL AND custody_version=2"));
            assertEquals("1",value(c,"SELECT count(*) FROM dispatch.custody_movement"));
        }
        install(db,realm);assertEquals(before,physicalFacts(db),"Forward migration preserves every original physical/financial/intake/history value");
        assertEquals(history,Arrays.stream(db.flyway("65",realm).info().applied()).limit(61).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        assertEquals(0,db.flyway("65",realm).migrate().migrationsExecuted);
        assertEquals(beforeFeed,tx.execute(s->reader.read(0,50)),"V1 stable identity/position/cursor and original exact set survive upgrade");
        var lifecycle=new com.elogistic.backend.dispatch.internal.infrastructure.JdbcLinehaulOccurrences(source,true,"TEST",true);
        var after=tx.execute(s->lifecycle.readLifecycle(0,50));assertEquals(1,after.items().size());
        var old=beforeFeed.items().getFirst();var retained=after.items().getFirst();
        assertEquals(old.id(),retained.id());assertEquals(old.position(),retained.position());assertEquals(old.parcelIds(),retained.parcelIds());
        assertEquals(com.elogistic.backend.dispatch.api.LinehaulOccurrences.CauseKind.OUTBOUND_HANDOVER,retained.causeKind());assertEquals(old.movementId(),retained.causeId());
        try(var c=db.migrationConnection();var role=c.createStatement()){
            role.execute("SET ROLE "+db.owner());
            for(String table:List.of("linehaul_transport_event","linehaul_receiving_scan","linehaul_receiving_receipt","linehaul_receiving_item","linehaul_receiving_discrepancy"))
                assertEquals("0",value(c,"SELECT count(*) FROM dispatch."+table),"Migration must not invent transport/receiving/discrepancy facts");
        }
    }
    private static Map<String,String> physicalFacts(PostgresTestcontainersSupport.Database db)throws Exception{
        var result=new TreeMap<String,String>();
        try(var c=db.migrationConnection();var role=c.createStatement()){
            role.execute("SET ROLE "+db.owner());
            for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event","finance.pilot_shipping_obligation",
                "dispatch.pilot_intake_scan","dispatch.pilot_intake_acceptance","dispatch.pilot_custody","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal",
                "dispatch.linehaul_trip","dispatch.linehaul_trip_assignment","dispatch.linehaul_trip_revision","dispatch.linehaul_manifest_allocation","dispatch.linehaul_handover_scan","dispatch.linehaul_handover_confirmation","dispatch.custody_movement_item","dispatch.station_command_receipt","dispatch.station_command_audit"))
                result.put(table,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
            result.put("dispatch.custody_movement",value(c,"SELECT md5(jsonb_agg(to_jsonb(t)-ARRAY['movement_kind','receiving_receipt_id'] ORDER BY t.id)::text) FROM dispatch.custody_movement t"));
            result.put("dispatch.linehaul_shipment_occurrence",value(c,"SELECT md5(jsonb_agg(to_jsonb(t)-ARRAY['transport_event_id','receiving_receipt_id'] ORDER BY t.position)::text) FROM dispatch.linehaul_shipment_occurrence t"));
        }return result;
    }
    private static int ownedTables(PostgresTestcontainersSupport.Database db)throws Exception{
        try(var c=db.runtimeConnection();var q=c.prepareStatement("SELECT count(*) FROM pg_tables WHERE tableowner=? AND schemaname IN('platform','identity','merchant','orders','pricing','finance','dispatch','notification')")){
            q.setString(1,db.owner());try(var r=q.executeQuery()){assertTrue(r.next());return r.getInt(1);}
        }
    }
    void upgrade()throws Exception {
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(61,db.flyway("64").migrate().migrationsExecuted);assertEquals(195,ownedTables(db));
        var history=Arrays.stream(db.flyway("64").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        String rolesSql="SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.rolname)::text) FROM(SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles)x";
        String membersSql="SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM pg_auth_members x";
        Map<String,String> before;String roles,members;
        try(var c=db.runtimeConnection()){before=functions(c);roles=value(c,rolesSql);members=value(c,membersSql);}
        var flyway=candidate(db);assertEquals(1,flyway.migrate().migrationsExecuted);assertEquals(200,ownedTables(db));
        flyway.validate();assertEquals(0,flyway.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(flyway.info().applied()).limit(61).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection();var s=c.createStatement()) {
            var after=functions(c);for(var entry:before.entrySet())assertEquals(entry.getValue(),after.remove(entry.getKey()),entry.getKey());
            assertEquals(roles,value(c,rolesSql));assertEquals(members,value(c,membersSql));
            var exposed=new TreeSet<String>();
            for(String oid:after.keySet())try(var q=c.prepareStatement("SELECT n.nspname||'.'||p.proname,has_function_privilege(current_user,p.oid,'EXECUTE'),p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],p.proowner=n.nspowner,NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid=?::oid")){
                q.setString(1,oid);try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(6));if(r.getBoolean(2)){exposed.add(r.getString(1));for(int n=3;n<=5;n++)assertTrue(r.getBoolean(n));}}
            }
            assertEquals(Set.of("dispatch.linehaul_transport_read","dispatch.linehaul_transport_command","dispatch.linehaul_receiving_read","dispatch.linehaul_receiving_command"),exposed);
            for(String table:List.of("linehaul_transport_event","linehaul_receiving_scan","linehaul_receiving_receipt","linehaul_receiving_item","linehaul_receiving_discrepancy"))try(var r=s.executeQuery("SELECT c.relowner=n.nspowner,has_table_privilege(current_user,c.oid,'SELECT'),has_table_privilege(current_user,c.oid,'INSERT'),has_table_privilege(current_user,c.oid,'UPDATE'),has_table_privilege(current_user,c.oid,'DELETE') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.oid='dispatch."+table+"'::regclass")){
                assertTrue(r.next());assertTrue(r.getBoolean(1));for(int n=2;n<=5;n++)assertFalse(r.getBoolean(n));
            }
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(62,candidate(fresh).migrate().migrationsExecuted);assertEquals(200,ownedTables(fresh));
        candidate(fresh).validate();
        installOriginRead66(db,UUID.fromString("10000000-0000-4000-8000-000000000001"));
        installNextLeg67(db,UUID.fromString("10000000-0000-4000-8000-000000000001"));
        installCurrentLeg68(db,UUID.fromString("10000000-0000-4000-8000-000000000001"));
        var fresh66=PostgresTestcontainersSupport.database(postgres);assertEquals(63,fresh66.flyway("66").migrate().migrationsExecuted);assertEquals(200,ownedTables(fresh66));
        fresh66.flyway("66").validate();assertEquals(0,fresh66.flyway("66").migrate().migrationsExecuted);
    }
}
