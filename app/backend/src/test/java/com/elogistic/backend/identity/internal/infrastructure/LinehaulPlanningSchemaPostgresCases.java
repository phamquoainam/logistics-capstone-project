package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Real fresh/forward upgrade and effective privileges; no business-runtime claim. */
final class LinehaulPlanningSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    LinehaulPlanningSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static Map<String,String> functions(Connection c)throws Exception{
        var result=new TreeMap<String,String>();try(var s=c.createStatement();var r=s.executeQuery("SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')")){
            while(r.next())result.put(r.getString(1),r.getString(2));}return result;
    }
    private static String snapshot(Connection c,String sql)throws Exception{try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}}
    void upgrade()throws Exception{
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(57,db.flyway("60").migrate().migrationsExecuted);
        var old=Arrays.stream(db.flyway("60").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> before;String roles,members;
        String rolesSql="SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.rolname)::text) FROM(SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles)x";
        String membersSql="SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM pg_auth_members x";
        try(var c=db.runtimeConnection()){before=functions(c);roles=snapshot(c,rolesSql);members=snapshot(c,membersSql);}
        assertEquals(1,db.flyway("61").migrate().migrationsExecuted);assertTrue(db.flyway("61").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("61").migrate().migrationsExecuted);
        assertEquals(old,Arrays.stream(db.flyway("61").info().applied()).limit(57).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection();var q=c.createStatement()){
            var after=functions(c);assertTrue(after.entrySet().containsAll(before.entrySet()),"Every previous function OID/owner/ACL/search_path must remain exact");
            assertEquals(roles,snapshot(c,rolesSql));assertEquals(members,snapshot(c,membersSql));
            var executable=new TreeSet<String>();for(var entry:after.entrySet())if(!before.containsKey(entry.getKey())){
                try(var s=c.prepareStatement("SELECT n.nspname||'.'||p.proname,has_function_privilege(current_user,p.oid,'EXECUTE'),p.prosecdef,p.proowner=n.nspowner,'search_path=pg_catalog'=ANY(p.proconfig),NOT EXISTS(SELECT 1 FROM aclexplode(p.proacl) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid=?::oid")){
                    s.setString(1,entry.getKey());try(var r=s.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(6));if(r.getBoolean(2)){executable.add(r.getString(1));for(int n=3;n<=5;n++)assertTrue(r.getBoolean(n));}}
                }
            }
            assertEquals(Set.of("dispatch.linehaul_trip_read","dispatch.linehaul_trip_command","dispatch.courier_linehaul_trip_read"),executable);
            for(String name:List.of("linehaul_trip","linehaul_trip_revision","linehaul_trip_assignment","linehaul_manifest_allocation")){
                try(var r=q.executeQuery("SELECT c.relowner=n.nspowner,has_table_privilege(current_user,c.oid,'SELECT'),has_table_privilege(current_user,c.oid,'INSERT'),has_table_privilege(current_user,c.oid,'UPDATE'),has_table_privilege(current_user,c.oid,'DELETE') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.oid='dispatch."+name+"'::regclass")){
                    assertTrue(r.next());assertTrue(r.getBoolean(1));for(int n=2;n<=5;n++)assertFalse(r.getBoolean(n));}
                assertEquals("42501",assertThrows(SQLException.class,()->q.executeQuery("SELECT * FROM dispatch."+name)).getSQLState());
            }
            for(String sql:List.of("SELECT dispatch.linehaul_trip_read(gen_random_uuid(),gen_random_uuid(),1,'TEST',gen_random_uuid(),'LIST','{}')","SELECT dispatch.courier_linehaul_trip_read(gen_random_uuid(),gen_random_uuid(),1,'TEST','LIST','{}')")){
                var e=assertThrows(SQLException.class,()->q.executeQuery(sql));assertEquals("42501",e.getSQLState());assertTrue(e.getMessage().contains("SESSION_INVALID"));}
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(58,fresh.flyway("61").migrate().migrationsExecuted);assertTrue(fresh.flyway("61").validateWithResult().validationSuccessful);
    }
}
