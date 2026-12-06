package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated forward migration and least-privilege verification, no native activation. */
final class DeliveryAssignmentSchemaPostgresCases {
    static void upgrade(org.testcontainers.postgresql.PostgreSQLContainer postgres) throws Exception {
        var db=PostgresTestcontainersSupport.database(postgres);
        assertEquals(68,db.flyway("71").migrate().migrationsExecuted);
        var history=Arrays.stream(db.flyway("71").info().applied()).map(x->x.getVersion()+":"+x.getChecksum()).toList();
        String objects="SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('orders','dispatch','identity','platform') UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner||':'||p.prosecdef FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('orders','dispatch','identity','platform')";
        Map<String,String> before;
        try(var c=db.runtimeConnection()){before=metadata(c,objects);}
        assertEquals(1,db.flyway("72").migrate().migrationsExecuted);
        db.flyway("72").validate();assertEquals(0,db.flyway("72").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("72").info().applied()).limit(history.size()).map(x->x.getVersion()+":"+x.getChecksum()).toList());
        try(var c=db.runtimeConnection();var s=c.createStatement()){
            var after=metadata(c,objects);before.forEach((key,value)->assertEquals(value,after.get(key),key));
            for(String table:List.of("dispatch.delivery_assignment","dispatch.delivery_assignment_item")){
                try(var r=s.executeQuery("SELECT count(*) FROM "+table)){assertTrue(r.next());assertEquals(0,r.getLong(1));}
                try(var r=s.executeQuery("SELECT pg_get_userbyid(c.relowner)=pg_get_userbyid(n.nspowner) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE c.oid='"+table+"'::regclass")){assertTrue(r.next());assertTrue(r.getBoolean(1));}
                for(String privilege:List.of("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER")){
                    try(var r=s.executeQuery("SELECT has_table_privilege(current_user,'"+table+"','"+privilege+"')")){
                        assertTrue(r.next());assertEquals(Set.of("SELECT","INSERT").contains(privilege),r.getBoolean(1),table+":"+privilege);
                    }
                }
            }
            for(String function:List.of("dispatch.guard_delivery_assignment()","dispatch.guard_delivery_assignment_item()","dispatch.require_complete_delivery_assignment()")){
                try(var r=s.executeQuery("SELECT has_function_privilege(current_user,'"+function+"','EXECUTE')")){assertTrue(r.next());assertFalse(r.getBoolean(1));}
            }
            try(var r=s.executeQuery("""
                SELECT p.proowner=n.nspowner,p.prosecdef,p.proconfig=ARRAY['search_path=pg_catalog'],
                 has_function_privilege(current_user,p.oid,'EXECUTE'),NOT o.rolcanlogin,
                 NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
                FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles o ON o.oid=p.proowner
                WHERE p.oid='dispatch.delivery_assignment_candidates(uuid,uuid,bigint,text,uuid,uuid,integer)'::regprocedure
                """)){
                assertTrue(r.next());for(int i=1;i<=6;i++)assertTrue(r.getBoolean(i));assertFalse(r.next());
            }
            try(var r=s.executeQuery("SELECT has_function_privilege(current_user,'identity.linehaul_driver_snapshot(uuid,text)','EXECUTE')")){
                assertTrue(r.next());assertFalse(r.getBoolean(1));
            }
            for(String table:List.of("dispatch.delivery_assignment_source","orders.terminal_delivery_source")){
                try(var r=s.executeQuery("SELECT count(*) FROM "+table)){assertTrue(r.next());assertEquals(2,r.getLong(1));}
                try(var r=s.executeQuery("SELECT has_table_privilege(current_user,'"+table+"','INSERT')")){assertTrue(r.next());assertFalse(r.getBoolean(1));}
            }
            for(String table:List.of("dispatch.delivery_assignment_revision","orders.terminal_delivery_revision")){
                try(var r=s.executeQuery("SELECT count(*) FROM "+table)){assertTrue(r.next());assertEquals(0,r.getLong(1));}
            }
        }
    }
    private static Map<String,String> metadata(Connection c,String sql)throws SQLException{
        var values=new TreeMap<String,String>();try(var s=c.createStatement();var rows=s.executeQuery(sql)){
            while(rows.next())values.put(rows.getString(1),rows.getString(2));
        }return values;
    }
}
