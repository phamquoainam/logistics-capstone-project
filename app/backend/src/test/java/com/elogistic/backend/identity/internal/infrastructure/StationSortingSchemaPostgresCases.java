package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Empty/upgrade and effective privileges only; this is not genuine Sorting cohort acceptance. */
final class StationSortingSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    StationSortingSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static Map<String,String> functions(Connection c)throws Exception {
        var result=new TreeMap<String,String>();
        try(var q=c.createStatement();var r=q.executeQuery("SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')")){
            while(r.next())result.put(r.getString(1),r.getString(2));
        }return result;
    }
    private static String roles(Connection c)throws Exception {
        try(var q=c.createStatement();var r=q.executeQuery("SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.rolname)::text) FROM(SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles)x")){assertTrue(r.next());return r.getString(1);}
    }
    private static String memberships(Connection c)throws Exception {
        try(var q=c.createStatement();var r=q.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM pg_auth_members x")){assertTrue(r.next());return r.getString(1);}
    }
    void v58UpgradePreservesAllOldAclHistoryAndNarrowRuntimeExecute()throws Exception {
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(55,db.flyway("58").migrate().migrationsExecuted);
        var checksums=Arrays.stream(db.flyway("58").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> before;String roles,members;
        try(var c=db.runtimeConnection()){before=functions(c);roles=roles(c);members=memberships(c);}
        assertEquals(1,db.flyway("latest").migrate().migrationsExecuted);
        assertTrue(db.flyway("latest").validateWithResult().validationSuccessful);
        assertEquals(0,db.flyway("latest").migrate().migrationsExecuted);
        assertEquals(checksums,Arrays.stream(db.flyway("latest").info().applied()).limit(55).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection();var q=c.createStatement()){
            assertTrue(functions(c).entrySet().containsAll(before.entrySet()),"Every previous function owner/ACL/config must stay unchanged");
            assertEquals(roles,roles(c));assertEquals(members,memberships(c));
            for(String table:List.of("station_sort_decision","station_sort_current","station_parcel_allocation","station_command_receipt","station_command_audit")){
                try(var r=q.executeQuery("SELECT c.relowner=n.nspowner,has_table_privilege(current_user,c.oid,'SELECT'),has_table_privilege(current_user,c.oid,'INSERT'),has_table_privilege(current_user,c.oid,'UPDATE'),has_table_privilege(current_user,c.oid,'DELETE') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.oid='dispatch."+table+"'::regclass")){
                    assertTrue(r.next());assertTrue(r.getBoolean(1));for(int i=2;i<=5;i++)assertFalse(r.getBoolean(i));
                }
                assertEquals("42501",assertThrows(SQLException.class,()->q.executeQuery("SELECT * FROM dispatch."+table)).getSQLState());
            }
            for(String signature:List.of("dispatch.station_sort_read(uuid,uuid,bigint,text,uuid,text,jsonb)","dispatch.station_sort_confirm(uuid,uuid,bigint,text,uuid,uuid,uuid,jsonb,jsonb)")){
                try(var statement=c.prepareStatement("SELECT p.prosecdef,p.proowner=n.nspowner,'search_path=pg_catalog'=ANY(p.proconfig),has_function_privilege(current_user,p.oid,'EXECUTE'),NOT EXISTS(SELECT 1 FROM aclexplode(p.proacl) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid=?::regprocedure")){
                    statement.setString(1,signature);try(var r=statement.executeQuery()){assertTrue(r.next());for(int i=1;i<=5;i++)assertTrue(r.getBoolean(i));}
                }
            }
            for(String signature:List.of("identity.station_operations_session_bound(uuid,uuid,bigint,text)","dispatch.station_require_authority(uuid,uuid,bigint,text,uuid,text)","dispatch.station_require_coverage_window(jsonb)","dispatch.station_require_sort_facts(uuid,text,jsonb)","dispatch.station_sort_json(uuid)")){
                try(var statement=c.prepareStatement("SELECT has_function_privilege(current_user,?::regprocedure,'EXECUTE')")){
                    statement.setString(1,signature);try(var r=statement.executeQuery()){assertTrue(r.next());assertFalse(r.getBoolean(1));}
                }
            }
            try(var statement=c.prepareStatement("SELECT dispatch.station_sort_read(?,?,1,'TEST',?,'CURRENT',?::jsonb)")){
                statement.setObject(1,UUID.randomUUID());statement.setObject(2,UUID.randomUUID());statement.setObject(3,UUID.randomUUID());statement.setString(4,"{\"parcelId\":\""+UUID.randomUUID()+"\"}");
                var denied=assertThrows(SQLException.class,statement::executeQuery);assertEquals("42501",denied.getSQLState());
                assertTrue(denied.getMessage().contains("SESSION_INVALID"),()->denied.getMessage().lines().findFirst().orElse("SQL guard rejected without its session classification"));
            }
        }
        try(var c=db.migrationConnection();var q=c.createStatement()){
            q.execute("SET ROLE "+db.owner());
            for(String table:List.of("station_sort_decision","station_sort_current","station_parcel_allocation","station_command_receipt","station_command_audit")){
                try(var r=q.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(r.next());assertEquals(0,r.getInt(1));}
            }
            // Owner-only validation fixtures, not a substitute for the genuine published-window case.
            String window="{\"coverageId\":\"10000000-0000-4000-8000-000000000001\",\"publishedVersion\":2,\"effectiveFrom\":\""+java.time.Instant.now().minusSeconds(60)+"\",\"effectiveTo\":null}";
            q.execute("SELECT dispatch.station_require_coverage_window('"+window+"'::jsonb)");
            for(String invalid:List.of(window.replace("\"effectiveTo\":null","\"effectiveTo\":\"infinity\""),window.replace("\"publishedVersion\":2","\"publishedVersion\":1"),window.replace("\"effectiveTo\":null","\"effectiveTo\":null,\"actorId\":null"))){
                var denied=assertThrows(SQLException.class,()->q.execute("SELECT dispatch.station_require_coverage_window('"+invalid+"'::jsonb)"));assertEquals("23514",denied.getSQLState());assertTrue(denied.getMessage().startsWith("ERROR: VALIDATION_FAILED"));
            }
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);
        assertEquals(56,fresh.flyway("latest").migrate().migrationsExecuted);
        assertTrue(fresh.flyway("latest").validateWithResult().validationSuccessful);
    }
}
