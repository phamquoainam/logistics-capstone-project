package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Forward-only upgrade and privilege proof; no shared target is touched. */
final class ManifestCurrentCustodySchemaPostgresCases {
    private static final String READER="dispatch.station_manifest_read(uuid,uuid,bigint,text,uuid,text,jsonb)";
    private final PostgreSQLContainer postgres;
    ManifestCurrentCustodySchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static Map<String,String> functions(Connection c,boolean definition)throws Exception{
        var result=new TreeMap<String,String>();
        String value=definition?"md5(pg_get_functiondef(p.oid))":"p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'')||':'||p.prosecdef::text";
        try(var q=c.createStatement();var rows=q.executeQuery("SELECT p.oid::text,"+value+" FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification') AND p.prokind IN('f','p')")){
            while(rows.next())result.put(rows.getString(1),rows.getString(2));
        }return result;
    }
    private static String scalar(Connection c,String sql)throws Exception{try(var q=c.createStatement();var rows=q.executeQuery(sql)){assertTrue(rows.next());return rows.getString(1);}}
    void upgrade()throws Exception{
        var db=PostgresTestcontainersSupport.database(postgres);db.flyway("74").migrate();
        var history=Arrays.stream(db.flyway("74").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();assertEquals(71,history.size());
        Map<String,String> acl,definitions;var privateReads=new TreeMap<String,String>();String roles,members,relations,reader;
        try(var c=db.runtimeConnection()){
            acl=functions(c,false);definitions=functions(c,true);reader=scalar(c,"SELECT '"+READER+"'::regprocedure::oid::text");
            for(String table:List.of("pilot_custody","station_sort_current","station_sort_decision","station_manifest","station_manifest_item"))privateReads.put(table,scalar(c,"SELECT has_table_privilege(current_user,'dispatch."+table+"','SELECT')::text"));
            roles=scalar(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.rolname)::text) FROM (SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles) r");
            members=scalar(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r");
            relations=scalar(c,"SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.oid)::text) FROM (SELECT c.oid,c.relowner,c.relacl,c.relkind FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')) x");
        }
        assertEquals(1,db.flyway("74.1").migrate().migrationsExecuted);assertTrue(db.flyway("74.1").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("74.1").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("74.1").info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            assertEquals(acl,functions(c,false),"Every existing function OID/owner/ACL/security/search_path is unchanged");
            var after=functions(c,true);assertEquals(definitions.keySet(),after.keySet());assertNotEquals(definitions.get(reader),after.get(reader));
            for(var entry:definitions.entrySet())if(!entry.getKey().equals(reader))assertEquals(entry.getValue(),after.get(entry.getKey()),"Only one existing read body may change");
            assertEquals(roles,scalar(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.rolname)::text) FROM (SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles) r"));
            assertEquals(members,scalar(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r"));
            assertEquals(relations,scalar(c,"SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.oid)::text) FROM (SELECT c.oid,c.relowner,c.relacl,c.relkind FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')) x"));
            assertEquals("true",scalar(c,"SELECT has_function_privilege(current_user,'"+READER+"','EXECUTE')::text"));
            for(String table:List.of("pilot_custody","station_sort_current","station_sort_decision","station_manifest","station_manifest_item")){
                assertEquals(privateReads.get(table),scalar(c,"SELECT has_table_privilege(current_user,'dispatch."+table+"','SELECT')::text"),"Existing legacy reads cannot be silently expanded or revoked");
                if("false".equals(privateReads.get(table)))try(var q=c.createStatement()){assertEquals("42501",assertThrows(SQLException.class,()->q.executeQuery("SELECT * FROM dispatch."+table)).getSQLState());}
            }
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(72,fresh.flyway("74.1").migrate().migrationsExecuted);assertTrue(fresh.flyway("74.1").validateWithResult().validationSuccessful);
    }
}
