package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Disposable PG18 only. No named-target activation or physical acceptance. */
final class LinehaulIncidentHandlingSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    LinehaulIncidentHandlingSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static String scalar(Connection c,String sql)throws Exception{
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
    }
    private static Set<String> runtimeFunctions(Connection c)throws Exception{
        var values=new TreeSet<String>();try(var s=c.createStatement();var r=s.executeQuery("SELECT p.oid::regprocedure::text FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification') AND has_function_privilege(current_user,p.oid,'EXECUTE')")){
            while(r.next())values.add(r.getString(1));
        }return values;
    }
    void upgradeAndFresh()throws Exception{
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(73,db.flyway("75").migrate().migrationsExecuted);
        var history=Arrays.stream(db.flyway("75").info().applied()).map(x->x.getVersion()+":"+x.getChecksum()).toList();
        String roles,members,schemas;Set<String> before;
        String roleSql="SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY r.oid)::text) FROM pg_roles r";
        String memberSql="SELECT coalesce(md5(jsonb_agg(to_jsonb(r) ORDER BY to_jsonb(r)::text)::text),'EMPTY') FROM pg_auth_members r";
        String schemaSql="SELECT md5(jsonb_agg(jsonb_build_array(n.oid,n.nspowner,n.nspacl) ORDER BY n.oid)::text) FROM pg_namespace n WHERE n.nspname IN('identity','merchant','orders','pricing','dispatch','finance','warehouse','routing','notification')";
        try(var c=db.runtimeConnection()){before=runtimeFunctions(c);roles=scalar(c,roleSql);members=scalar(c,memberSql);schemas=scalar(c,schemaSql);}
        assertEquals(1,db.flyway("76").migrate().migrationsExecuted);assertTrue(db.flyway("76").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("76").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("76").info().applied()).limit(history.size()).map(x->x.getVersion()+":"+x.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            var after=runtimeFunctions(c);assertTrue(after.containsAll(before));after.removeAll(before);
            assertEquals(Set.of("dispatch.linehaul_incident_case_read(uuid,uuid,bigint,text,uuid,text,jsonb)","dispatch.linehaul_incident_case_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb)"),after);
            assertEquals(roles,scalar(c,roleSql));assertEquals(members,scalar(c,memberSql));assertEquals(schemas,scalar(c,schemaSql));
            for(String table:List.of("linehaul_incident_policy","linehaul_incident_case","linehaul_incident_case_event")){
                for(String privilege:List.of("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER"))assertEquals("false",scalar(c,"SELECT has_table_privilege(current_user,'dispatch."+table+"','"+privilege+"')::text"));
                assertEquals("true",scalar(c,"SELECT (t.relowner=n.nspowner AND NOT r.rolcanlogin)::text FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace JOIN pg_roles r ON r.oid=t.relowner WHERE t.oid='dispatch."+table+"'::regclass"));
            }
            assertEquals("false",scalar(c,"SELECT has_function_privilege(current_user,'dispatch.configure_local_incident_policy(text,bigint,text,interval,interval,text,timestamp with time zone)','EXECUTE')::text"));
            assertEquals("0",scalar(c,"SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND(p.proname LIKE 'linehaul_incident_%' OR p.proname='configure_local_incident_policy') AND EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')"));
            assertThrows(SQLException.class,()->scalar(c,"SELECT dispatch.configure_local_incident_policy('TEST',0,'CUR06_LOCAL_V1',INTERVAL '15 minutes',INTERVAL '120 minutes','ACTIVE',clock_timestamp()+INTERVAL '10 minutes')"));
        }
        try(var c=db.migrationConnection();var st=c.createStatement()){
            c.setAutoCommit(false);st.execute("SET LOCAL ROLE "+db.owner());st.execute("SET LOCAL argopost.operator_environment='TEST'");
            for(String table:List.of("linehaul_incident_policy","linehaul_incident_case","linehaul_incident_case_event"))assertEquals("0",scalar(c,"SELECT count(*) FROM dispatch."+table));
            String standard=scalar(c,"SELECT dispatch.configure_local_incident_policy('TEST',0,'CUR06_LOCAL_V1',INTERVAL '15 minutes',INTERVAL '120 minutes','ACTIVE',clock_timestamp()+INTERVAL '10 minutes')");assertTrue(standard.contains("CUR06_LOCAL_V1"));
            var point=c.setSavepoint();var bad=assertThrows(SQLException.class,()->scalar(c,"SELECT dispatch.configure_local_incident_policy('TEST',1,'CUR06_LOCAL_V1',INTERVAL '2 seconds',INTERVAL '5 seconds','ACTIVE',clock_timestamp()+INTERVAL '10 minutes')"));assertEquals("23514",bad.getSQLState());c.rollback(point);
            assertEquals("1",scalar(c,"SELECT count(*) FROM dispatch.linehaul_incident_policy"));
            scalar(c,"SELECT dispatch.configure_local_incident_policy('TEST',1,'CUR06_COMPONENT_V1',INTERVAL '2 seconds',INTERVAL '5 seconds','ACTIVE',clock_timestamp()+INTERVAL '10 minutes')");
            assertEquals("2",scalar(c,"SELECT version FROM dispatch.linehaul_incident_current_policy('TEST')"));c.commit();
        }
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(74,fresh.flyway("76").migrate().migrationsExecuted);assertTrue(fresh.flyway("76").validateWithResult().validationSuccessful);
        try(var c=fresh.migrationConnection();var st=c.createStatement()){
            c.setAutoCommit(false);st.execute("SET LOCAL ROLE "+fresh.owner());st.execute("SET LOCAL argopost.operator_environment='TEST'");
            assertEquals("0",scalar(c,"SELECT count(*) FROM dispatch.linehaul_incident_policy"));
            var point=c.setSavepoint();var absent=assertThrows(SQLException.class,()->scalar(c,"SELECT dispatch.linehaul_incident_current_policy('TEST')"));assertEquals("23514",absent.getSQLState());assertTrue(absent.getMessage().startsWith("ERROR: TRANSFER_UNAVAILABLE"));c.rollback(point);
            scalar(c,"SELECT dispatch.configure_local_incident_policy('TEST',0,'CUR06_COMPONENT_V1',INTERVAL '2 seconds',INTERVAL '5 seconds','ACTIVE',clock_timestamp()+INTERVAL '500 milliseconds')");c.commit();
            // Actual wall-clock expiration; no report/policy timestamps are backdated.
            Thread.sleep(650);st.execute("SET LOCAL ROLE "+fresh.owner());st.execute("SET LOCAL argopost.operator_environment='TEST'");
            var expired=assertThrows(SQLException.class,()->scalar(c,"SELECT dispatch.linehaul_incident_current_policy('TEST')"));assertEquals("23514",expired.getSQLState());assertTrue(expired.getMessage().startsWith("ERROR: TRANSFER_UNAVAILABLE"));c.rollback();
        }
    }
}
