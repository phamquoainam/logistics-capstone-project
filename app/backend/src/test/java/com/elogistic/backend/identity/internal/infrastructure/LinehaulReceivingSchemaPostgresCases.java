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
    }
}
