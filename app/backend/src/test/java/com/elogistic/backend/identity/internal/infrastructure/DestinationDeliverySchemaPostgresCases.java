package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.IsolatedAdminTestDatabase;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated native schema proof, never named-target activation or eligibility. */
final class DestinationDeliverySchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    DestinationDeliverySchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static String scalar(Connection c,String sql)throws SQLException{
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
    }
    private static Map<String,String> tables(PostgresTestcontainersSupport.Database db)throws Exception{
        var result=new TreeMap<String,String>();var names=new ArrayList<String[]>();
        try(var c=db.migrationConnection();var s=c.createStatement();var r=s.executeQuery("""
            SELECT n.nspname||'.'||t.relname,pg_get_userbyid(t.relowner),coalesce(t.relacl::text,'')
            FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace WHERE t.relkind IN('r','p')
            AND n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','routing','warehouse','notification')
            ORDER BY n.nspname,t.relname
            """)){
            while(r.next())names.add(new String[]{r.getString(1),r.getString(2),r.getString(3)});
        }
        try(var c=db.migrationConnection();var s=c.createStatement()){
            for(var t:names){
                assertTrue(t[0].matches("[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*"));assertTrue(t[1].matches("[a-z][a-z0-9_]{0,62}"));
                s.execute("SET ROLE "+t[1]);
                result.put(t[0],t[1]+":"+t[2]+":"+scalar(c,"SELECT coalesce(md5(string_agg(row_to_json(t)::text,E'\\n' ORDER BY row_to_json(t)::text)),'EMPTY') FROM "+t[0]+" t"));
            }
        }return result;
    }
    private static Map<String,String> functions(Connection c)throws Exception{
        var result=new TreeMap<String,String>();
        try(var s=c.createStatement();var r=s.executeQuery("""
            SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'')||':'||p.prosecdef
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','routing','warehouse','notification')
            """)){while(r.next())result.put(r.getString(1),r.getString(2));}return result;
    }
    static void install(PostgresTestcontainersSupport.Database db,UUID realm)throws Exception{
        // Nam owns69. If its actual source is present, apply it normally BEFORE
        // the V70 snapshot. An absent69 here is an explicit component-test gap,
        // never permission to skip its ordered integration on named targets.
        var boundary=org.flywaydb.core.api.MigrationVersion.fromVersion("70");
        String base=Arrays.stream(db.flyway("latest",realm).info().all()).map(m->m.getVersion())
            .filter(Objects::nonNull).filter(v->v.compareTo(boundary)<0).max(Comparator.naturalOrder()).orElseThrow().toString();
        assertTrue(Set.of("68","69").contains(base));
        db.flyway(base,realm).migrate();
        var history=Arrays.stream(db.flyway(base,realm).info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        assertTrue(history.getLast().startsWith("68:")||history.getLast().startsWith("69:"));
        var before=tables(db);Map<String,String> oldFunctions;String roles,members,schemas;
        try(var c=db.runtimeConnection()){
            oldFunctions=functions(c);roles=scalar(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r");
            members=scalar(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r");
            schemas=scalar(c,"SELECT md5(jsonb_agg(jsonb_build_array(nspname,nspowner,nspacl) ORDER BY nspname)::text) FROM pg_namespace WHERE nspname NOT LIKE 'pg_temp_%' AND nspname NOT LIKE 'pg_toast_temp_%'");
        }
        assertEquals(1,db.flyway("70",realm).migrate().migrationsExecuted);db.flyway("70",realm).validate();assertEquals(0,db.flyway("70",realm).migrate().migrationsExecuted);
        assertEquals(before,tables(db),"No old table owner/ACL/data change and no new table");
        assertEquals(history,Arrays.stream(db.flyway("70",realm).info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            var after=functions(c);for(var e:oldFunctions.entrySet())assertEquals(e.getValue(),after.remove(e.getKey()),e.getKey());assertEquals(1,after.size());
            assertEquals(roles,scalar(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r"));
            assertEquals(members,scalar(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r"));
            assertEquals(schemas,scalar(c,"SELECT md5(jsonb_agg(jsonb_build_array(nspname,nspowner,nspacl) ORDER BY nspname)::text) FROM pg_namespace WHERE nspname NOT LIKE 'pg_temp_%' AND nspname NOT LIKE 'pg_toast_temp_%'"));
            try(var s=c.createStatement();var r=s.executeQuery("""
                SELECT p.oid::text,p.proowner=n.nspowner,p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],
                 has_function_privilege(current_user,p.oid,'EXECUTE'),NOT o.rolcanlogin,
                 NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
                FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles o ON o.oid=p.proowner
                WHERE p.oid='dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
                """)){
                assertTrue(r.next());assertTrue(after.containsKey(r.getString(1)));for(int i=2;i<=7;i++)assertTrue(r.getBoolean(i));assertFalse(r.next());
            }
            assertEquals("false",scalar(c,"SELECT has_schema_privilege('dispatch_network_writer','dispatch','CREATE')::text"));
            assertEquals("false",scalar(c,"SELECT has_schema_privilege('identity_staff_writer','identity','CREATE')::text"));
            assertEquals("true",scalar(c,"SELECT (indisvalid AND indisready)::text FROM pg_index WHERE indexrelid='dispatch.linehaul_discrepancy_affected_open'::regclass"));
        }
    }
    void upgrade()throws Exception{
        UUID realm=UUID.randomUUID();
        try(var owned=IsolatedAdminTestDatabase.create(postgres)){var db=owned.database();db.flyway("68",realm).migrate();install(db,realm);}
        try(var owned=IsolatedAdminTestDatabase.create(postgres)){
            var fresh=owned.database();
            fresh.flyway("70",realm).migrate();fresh.flyway("70",realm).validate();assertEquals(0,fresh.flyway("70",realm).migrate().migrationsExecuted);
            try(var c=fresh.runtimeConnection()){
                assertEquals("true",scalar(c,"SELECT has_function_privilege(current_user,'dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')::text"));
            }
        }
    }
}
