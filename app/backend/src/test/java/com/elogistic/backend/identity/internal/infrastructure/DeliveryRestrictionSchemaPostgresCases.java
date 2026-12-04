package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Schema/privilege proof only; no fabricated restriction or M5 workflow. */
final class DeliveryRestrictionSchemaPostgresCases {
    private final PostgreSQLContainer postgres;
    DeliveryRestrictionSchemaPostgresCases(PostgreSQLContainer postgres){this.postgres=postgres;}
    private static String value(Connection c,String sql)throws Exception{
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getString(1);}
    }
    private static boolean predicate(Connection c,String sql)throws Exception{
        try(var s=c.createStatement();var r=s.executeQuery(sql)){assertTrue(r.next());return r.getBoolean(1);}
    }
    private static Map<String,String> existingObjects(Connection c)throws Exception{
        var result=new TreeMap<String,String>();
        try(var s=c.createStatement();var r=s.executeQuery("SELECT 'f:'||p.oid,p.proowner::text||':'||coalesce(p.proacl::text,'')||':'||p.prosecdef::text||':'||coalesce(p.proconfig::text,'') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname IN('orders','identity','dispatch','merchant','finance','pricing','notification') UNION ALL SELECT 'r:'||c.oid,c.relowner::text||':'||coalesce(c.relacl::text,'') FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN('orders','identity','dispatch','merchant','finance','pricing','notification') UNION ALL SELECT 'n:'||oid,nspowner::text||':'||coalesce(nspacl::text,'') FROM pg_namespace WHERE nspname IN('orders','identity','dispatch','merchant','finance','pricing','notification')")){
            while(r.next())result.put(r.getString(1),r.getString(2));
        }return result;
    }
    private static void acl(PostgresTestcontainersSupport.Database db)throws Exception{
        try(var c=db.runtimeConnection()){
            for(String p:List.of("SELECT","INSERT"))assertEquals("true",value(c,"SELECT has_table_privilege(current_user,'orders.delivery_restriction_revision','"+p+"')::text"));
            for(String p:List.of("UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER"))assertEquals("false",value(c,"SELECT has_table_privilege(current_user,'orders.delivery_restriction_revision','"+p+"')::text"));
            assertEquals("0",value(c,"SELECT count(*) FROM pg_attribute a WHERE a.attrelid='orders.delivery_restriction_revision'::regclass AND a.attnum>0 AND NOT a.attisdropped AND has_column_privilege(current_user,a.attrelid,a.attname,'UPDATE')"));
            assertEquals("false",value(c,"SELECT has_table_privilege(current_user,'orders.delivery_restriction_revision','SELECT WITH GRANT OPTION')::text"));
            assertEquals("0",value(c,"SELECT count(*) FROM pg_class c CROSS JOIN LATERAL aclexplode(coalesce(c.relacl,acldefault('r',c.relowner))) a WHERE c.oid='orders.delivery_restriction_revision'::regclass AND a.grantee=0"));
            for(String fn:List.of("orders.guard_delivery_restriction_revision()","orders.require_complete_delivery_restriction_set()")){
                assertEquals("false",value(c,"SELECT has_function_privilege(current_user,'"+fn+"','EXECUTE')::text"));
                assertTrue(predicate(c,"SELECT NOT p.prosecdef AND p.proconfig=ARRAY['search_path=pg_catalog'] AND NOT EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0) FROM pg_proc p WHERE p.oid='"+fn+"'::regprocedure"));
            }
            for(String sql:List.of("UPDATE orders.delivery_restriction_revision SET revision=revision WHERE false","DELETE FROM orders.delivery_restriction_revision WHERE false","TRUNCATE orders.delivery_restriction_revision"))assertEquals("42501",assertThrows(SQLException.class,()->{try(var s=c.createStatement()){s.execute(sql);}}).getSQLState());
            assertEquals("42",value(c,"SELECT ('42'::xid8)::xid::text"));
            assertEquals("0",value(c,"SELECT count(*) FROM orders.delivery_restriction_revision"));
        }
    }
    void freshAndUpgrade()throws Exception{
        var db=PostgresTestcontainersSupport.database(postgres);assertEquals(65,db.flyway("68").migrate().migrationsExecuted);
        var history=Arrays.stream(db.flyway("68").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> before;String roles,members;
        try(var c=db.runtimeConnection()){
            before=existingObjects(c);roles=value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY oid)::text) FROM pg_roles r");members=value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(m) ORDER BY to_jsonb(m)::text)::text),'EMPTY') FROM pg_auth_members m");
        }
        assertEquals(1,db.flyway("69").migrate().migrationsExecuted);db.flyway("69").validate();assertEquals(0,db.flyway("69").migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(db.flyway("69").info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.runtimeConnection()){
            var after=existingObjects(c);for(var entry:before.entrySet())assertEquals(entry.getValue(),after.get(entry.getKey()),entry.getKey());
            assertEquals(roles,value(c,"SELECT md5(jsonb_agg(to_jsonb(r) ORDER BY oid)::text) FROM pg_roles r"));assertEquals(members,value(c,"SELECT coalesce(md5(jsonb_agg(to_jsonb(m) ORDER BY to_jsonb(m)::text)::text),'EMPTY') FROM pg_auth_members m"));
            assertEquals("1",value(c,"SELECT count(*) FROM information_schema.tables WHERE table_schema='orders' AND table_name='delivery_restriction_revision'"));
        }
        acl(db);
        var fresh=PostgresTestcontainersSupport.database(postgres);assertEquals(66,fresh.flyway("69").migrate().migrationsExecuted);fresh.flyway("69").validate();acl(fresh);
    }
}
