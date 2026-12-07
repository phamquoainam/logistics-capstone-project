package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Actual disposable PG18 fresh/forward upgrade; no shared target or physical report claim. */
final class LinehaulIncidentSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    LinehaulIncidentSchemaPostgresCases(PostgreSQLContainer postgres) { this.postgres=postgres; }
    private static String scalar(Connection c,String sql)throws Exception {
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
    }
    private static Map<String,String> functions(Connection c)throws Exception {
        var values=new TreeMap<String,String>();
        try(var s=c.createStatement();var r=s.executeQuery("SELECT p.oid::text,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||coalesce(array_to_string(p.proconfig,','),'') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')")){
            while(r.next())values.put(r.getString(1),r.getString(2));
        }return values;
    }
    private static Map<String,String> rows(PostgresTestcontainersSupport.Database db)throws Exception {
        var owners=new TreeMap<String,String>();var values=new TreeMap<String,String>();
        try(var c=db.migrationConnection();var s=c.createStatement()){
            try(var r=s.executeQuery("SELECT quote_ident(n.nspname)||'.'||quote_ident(t.relname),quote_ident(pg_get_userbyid(t.relowner)) FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace WHERE t.relkind='r' AND n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification') ORDER BY 1")){
                while(r.next())owners.put(r.getString(1),r.getString(2));
            }
            // The migration principal already owns the approved owner-switch path.
            // Read as each actual private owner; never grant Runtime extra visibility.
            for(var table:owners.entrySet()){
                s.execute("RESET ROLE");s.execute("SET ROLE "+table.getValue());
                values.put(table.getKey(),scalar(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table.getKey()+" t"));
            }
        }return values;
    }
    void upgradeAndFresh()throws Exception {
        var db=PostgresTestcontainersSupport.database(postgres);
        assertEquals(71,db.flyway("74").migrate().migrationsExecuted);
        var history=Arrays.stream(db.flyway("74").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        var beforeRows=rows(db);Map<String,String> beforeFunctions;String roles,members,schemas;
        String rolesSql="SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r";
        String membersSql="SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r";
        String schemasSql="SELECT md5(jsonb_agg(jsonb_build_array(n.oid,n.nspowner,n.nspacl) ORDER BY n.oid)::text) FROM pg_namespace n WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')";
        try(var c=db.runtimeConnection()){
            beforeFunctions=functions(c);roles=scalar(c,rolesSql);members=scalar(c,membersSql);schemas=scalar(c,schemasSql);
        }
        assertEquals(1,db.flyway("75").migrate().migrationsExecuted);
        assertTrue(db.flyway("75").validateWithResult().validationSuccessful);
        assertEquals(0,db.flyway("75").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("75").info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        var afterRows=rows(db);assertEquals("EMPTY",afterRows.remove("dispatch.linehaul_incident_report"));assertEquals(beforeRows,afterRows);
        try(var c=db.runtimeConnection();var s=c.createStatement()){
            var after=functions(c);assertTrue(after.entrySet().containsAll(beforeFunctions.entrySet()),"All old function OIDs/owners/ACL/search_path remain exact");
            assertEquals(roles,scalar(c,rolesSql));assertEquals(members,scalar(c,membersSql));assertEquals(schemas,scalar(c,schemasSql));
            var executable=new TreeSet<String>();
            try(var r=s.executeQuery("SELECT p.oid::text,p.oid::regprocedure::text,p.proowner=n.nspowner,p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],has_function_privilege(current_user,p.oid,'EXECUTE'),NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND p.proname LIKE '%linehaul_incident%'")){
                int count=0;while(r.next()){
                    count++;assertTrue(r.getBoolean(3));assertTrue(r.getBoolean(5));assertTrue(r.getBoolean(7));
                    if(r.getBoolean(6)){assertTrue(r.getBoolean(4));executable.add(r.getString(2));}
                }assertEquals(12,count);
            }
            assertEquals(Set.of("dispatch.linehaul_incident_courier_read(uuid,uuid,bigint,text,text,jsonb)","dispatch.linehaul_incident_courier_report(uuid,uuid,bigint,text,uuid,uuid,jsonb)","dispatch.linehaul_incident_ops_read(uuid,uuid,bigint,text,uuid,text,jsonb)"),executable);
            for(String privilege:List.of("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER"))
                assertEquals("false",scalar(c,"SELECT has_table_privilege(current_user,'dispatch.linehaul_incident_report','"+privilege+"')::text"));
            assertEquals("true",scalar(c,"SELECT (t.relowner=n.nspowner AND NOT role.rolcanlogin)::text FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace JOIN pg_roles role ON role.oid=t.relowner WHERE t.oid='dispatch.linehaul_incident_report'::regclass"));
            assertEquals("0",scalar(c,"SELECT count(*) FROM pg_policy WHERE polrelid='dispatch.linehaul_incident_report'::regclass"));
        }
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());
            try(var q=c.prepareStatement("SELECT dispatch.linehaul_incident_reason_valid(?)")){
                for(String reason:List.of("A","Báo trễ","🚚".repeat(1000))){q.setString(1,reason);try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(1));}}
                for(String reason:List.of(""," "," x","x ",String.valueOf((char)0x00A0)+"x","x"+String.valueOf((char)0x00A0),String.valueOf((char)1),"x"+String.valueOf((char)10)+"y","🚚".repeat(1001))){
                    q.setString(1,reason);try(var r=q.executeQuery()){assertTrue(r.next());assertFalse(r.getBoolean(1));}
                }
            }
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);
        assertEquals(72,fresh.flyway("latest").migrate().migrationsExecuted);
        assertTrue(fresh.flyway("latest").validateWithResult().validationSuccessful);
        assertEquals(0,fresh.flyway("latest").migrate().migrationsExecuted);
    }
}
