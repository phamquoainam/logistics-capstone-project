package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

final class LinehaulHandoverSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    LinehaulHandoverSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static Map<String,String> functions(Connection connection)throws Exception{
        var values=new TreeMap<String,String>();try(var s=connection.createStatement();var r=s.executeQuery("SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'')||':'||p.prosecdef FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','dispatch','orders','merchant','pricing','finance','routing','warehouse','notification')")){
            while(r.next())values.put(r.getString(1),r.getString(2));}return values;
    }
    private static String hash(Connection connection,String sql)throws Exception{try(var s=connection.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}}
    private static int ownedTables(PostgresTestcontainersSupport.Database db)throws Exception{
        try(var c=db.runtimeConnection();var q=c.prepareStatement("SELECT count(*) FROM pg_tables WHERE tableowner=? AND schemaname IN('platform','identity','merchant','orders','pricing','finance','dispatch','notification')")){
            q.setString(1,db.owner());try(var r=q.executeQuery()){assertTrue(r.next());return r.getInt(1);}
        }
    }
    void upgrade()throws Exception{
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(60,db.flyway("63").migrate().migrationsExecuted);assertEquals(190,ownedTables(db));
        var history=Arrays.stream(db.flyway("63").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        String rolesSql="SELECT md5(jsonb_agg(to_jsonb(x) ORDER BY x.rolname)::text) FROM(SELECT rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolcanlogin,rolreplication,rolbypassrls FROM pg_roles)x";
        String membersSql="SELECT coalesce(md5(jsonb_agg(to_jsonb(x) ORDER BY to_jsonb(x)::text)::text),'EMPTY') FROM pg_auth_members x";
        Map<String,String> before;String roles,members;try(var c=db.runtimeConnection()){before=functions(c);roles=hash(c,rolesSql);members=hash(c,membersSql);}
        assertEquals(1,db.flyway("64").migrate().migrationsExecuted);assertEquals(195,ownedTables(db));
        assertTrue(db.flyway("64").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("64").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("64").info().applied()).limit(60).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection();var statement=c.createStatement()){
            var after=functions(c);assertTrue(after.entrySet().containsAll(before.entrySet()),"All old function identities/owners/ACL/search paths/security modes remain exact");
            assertEquals(roles,hash(c,rolesSql));assertEquals(members,hash(c,membersSql));
            var executable=new TreeSet<String>();
            for(var entry:after.entrySet())if(!before.containsKey(entry.getKey()))try(var q=c.prepareStatement("SELECT n.nspname||'.'||p.proname,has_function_privilege(current_user,p.oid,'EXECUTE'),p.prosecdef,p.proowner=n.nspowner,'search_path=pg_catalog'=ANY(p.proconfig),NOT EXISTS(SELECT 1 FROM aclexplode(p.proacl) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE p.oid=?::oid")){
                q.setString(1,entry.getKey());try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(6));if(r.getBoolean(2)){executable.add(r.getString(1));for(int n=3;n<=5;n++)assertTrue(r.getBoolean(n));}}
            }
            assertEquals(Set.of("dispatch.linehaul_handover_ops_read","dispatch.linehaul_handover_ops_command","dispatch.courier_linehaul_handover_read","dispatch.courier_linehaul_handover_command","dispatch.linehaul_occurrences_read"),executable);
            try(var r=statement.executeQuery("SELECT to_regprocedure('dispatch.linehaul_occurrences_read(text,bigint,integer)') IS NULL,has_function_privilege(current_user,'dispatch.linehaul_occurrences_read(text,text,uuid,bigint,integer)','EXECUTE'),(SELECT array_agg(a.attname ORDER BY k.n)=ARRAY['shipment_id','position']::name[] FROM pg_index i CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY k(attnum,n) JOIN pg_attribute a ON a.attrelid=i.indrelid AND a.attnum=k.attnum WHERE i.indexrelid='dispatch.linehaul_occurrence_shipment_position'::regclass AND i.indisvalid AND i.indisready AND i.indpred IS NULL AND i.indexprs IS NULL)")){
                assertTrue(r.next());assertTrue(r.getBoolean(1));assertTrue(r.getBoolean(2));assertTrue(r.getBoolean(3));}
            for(String table:List.of("linehaul_handover_scan","linehaul_handover_confirmation","custody_movement","custody_movement_item","linehaul_shipment_occurrence")){
                try(var r=statement.executeQuery("SELECT c.relowner=n.nspowner,has_table_privilege(current_user,c.oid,'SELECT'),has_table_privilege(current_user,c.oid,'INSERT'),has_table_privilege(current_user,c.oid,'UPDATE'),has_table_privilege(current_user,c.oid,'DELETE') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.oid='dispatch."+table+"'::regclass")){
                    assertTrue(r.next());assertTrue(r.getBoolean(1));for(int n=2;n<=5;n++)assertFalse(r.getBoolean(n));}
                assertEquals("42501",assertThrows(SQLException.class,()->statement.executeQuery("SELECT * FROM dispatch."+table)).getSQLState());
            }
            assertEquals("42501",assertThrows(SQLException.class,()->statement.executeQuery("SELECT identity.linehaul_source_environment_bound('TEST')")).getSQLState());
            assertEquals("42501",assertThrows(SQLException.class,()->statement.executeQuery("SELECT dispatch.linehaul_handover_ops_read(gen_random_uuid(),gen_random_uuid(),1,'TEST',gen_random_uuid(),'LIST','{}')")).getSQLState());
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(61,fresh.flyway("64").migrate().migrationsExecuted);assertEquals(195,ownedTables(fresh));assertTrue(fresh.flyway("64").validateWithResult().validationSuccessful);
    }
}
