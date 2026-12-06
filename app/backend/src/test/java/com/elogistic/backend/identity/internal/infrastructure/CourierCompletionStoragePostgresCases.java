package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Bounded storage/ACL and old-branch compatibility only. No genuine POD/Delivered claim. */
final class CourierCompletionStoragePostgresCases {
    private static final List<String> TABLES = List.of("delivery_pod_reservation", "delivery_pod_evidence", "delivery_attempt");
    private static Map<String,String> inventory(Connection c) throws Exception {
        var result = new TreeMap<String,String>();
        try (var s=c.createStatement(); var r=s.executeQuery("""
            SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner||':'||p.prosecdef||':'||coalesce(p.proconfig::text,'')
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'n:'||n.oid,coalesce(n.nspacl::text,'')||':'||n.nspowner FROM pg_namespace n
            WHERE n.nspname NOT LIKE 'pg_%' AND n.nspname<>'information_schema'
            UNION ALL SELECT 'd:'||oid,coalesce(defaclacl::text,'') FROM pg_default_acl
            UNION ALL SELECT 'role:'||oid,rolsuper::text||':'||rolcreaterole||':'||rolcreatedb||':'||rolcanlogin||':'||rolreplication||':'||rolbypassrls FROM pg_roles
            UNION ALL SELECT 'membership:'||roleid||':'||member||':'||grantor,admin_option::text||':'||inherit_option||':'||set_option FROM pg_auth_members
            """)) { while(r.next()) result.put(r.getString(1),r.getString(2)); }
        return result;
    }
    private static List<String> history(PostgresTestcontainersSupport.Database db) {
        return Arrays.stream(db.flyway("latest").info().applied()).map(x->x.getVersion()+":"+x.getChecksum()).toList();
    }
    private static void apply(PostgresTestcontainersSupport.Database db) throws Exception {
        assertTrue(db.runtime().matches("[a-z0-9_]+"));
        String sql=Files.readString(Path.of("../../contracts/courier-delivery/orders-storage.sql")).replace("${runtimeRole}",db.runtime());
        try(var c=db.migrationConnection();var s=c.createStatement()) {
            c.setAutoCommit(false);s.execute("SET LOCAL ROLE "+db.owner());var before=inventory(c);
            String body;
            try(var r=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='orders.guard_terminal_delivery_revision()'::regprocedure")){assertTrue(r.next());body=r.getString(1).replace("\r\n","\n");}
            s.execute(sql);
            var after=inventory(c);before.forEach((key,value)->assertEquals(value,after.get(key),"OLD_ACL_OWNER_ROLE_PRESERVED:"+key));
            try(var r=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='orders.guard_terminal_delivery_revision()'::regprocedure")) {
                assertTrue(r.next());assertTrue(r.getString(1).replace("\r\n","\n").endsWith(body.substring(body.indexOf(" IF TG_OP<>"))),"ORIGINAL_V71_NONE_GUARD_RETAINED");
            }
            try(var r=s.executeQuery("SELECT count(*) FROM pg_proc WHERE pronamespace='orders'::regnamespace AND proname='guard_courier_delivery_metadata' AND NOT prosecdef AND proconfig @> ARRAY['search_path=pg_catalog']::TEXT[]")){assertTrue(r.next());assertEquals(1,r.getInt(1));}
            for(String table:TABLES)try(var r=s.executeQuery("SELECT count(*) FROM orders."+table)){assertTrue(r.next());assertEquals(0,r.getInt(1));}
            c.commit();
        }
        try(var c=db.runtimeConnection();var s=c.createStatement()) {
            for(String table:TABLES) {
                String name="orders."+table;
                try(var q=c.prepareStatement("SELECT has_table_privilege(current_user,?,'SELECT'),has_table_privilege(current_user,?,'INSERT'),has_table_privilege(current_user,?,'UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER'),has_table_privilege(current_user,?,'SELECT WITH GRANT OPTION')")) {
                    for(int i=1;i<=4;i++)q.setString(i,name);try(var r=q.executeQuery()){assertTrue(r.next());assertTrue(r.getBoolean(1));assertTrue(r.getBoolean(2));assertFalse(r.getBoolean(3));assertFalse(r.getBoolean(4));}
                }
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("UPDATE "+name+" SET original_key=original_key")).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("DELETE FROM "+name)).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("TRUNCATE "+name)).getSQLState());
                assertEquals("42501",assertThrows(SQLException.class,()->s.execute("INSERT INTO "+name+" DEFAULT VALUES")).getSQLState(),"Missing native source must not insert any metadata");
                try(var r=s.executeQuery("SELECT count(*) FROM "+name)){assertTrue(r.next());assertEquals(0,r.getInt(1));}
            }
            try(var r=s.executeQuery("SELECT has_function_privilege(current_user,'orders.guard_courier_delivery_metadata()','EXECUTE')")){assertTrue(r.next());assertFalse(r.getBoolean(1));}
            assertEquals("42501",assertThrows(SQLException.class,()->s.execute("SELECT orders.guard_courier_delivery_metadata()")).getSQLState());
            try(var r=s.executeQuery("SELECT count(*) FROM pg_trigger WHERE tgrelid IN('orders.delivery_pod_reservation'::regclass,'orders.delivery_pod_evidence'::regclass,'orders.delivery_attempt'::regclass) AND tgdeferrable AND tginitdeferred")){assertTrue(r.next());assertTrue(r.getInt(1)>=3);}
        }
    }
    static void verify(PostgreSQLContainer container,PostgresTestcontainersSupport.Database upgraded,UUID realm) throws Exception {
        var before=history(upgraded);apply(upgraded);assertEquals(before,history(upgraded));
        assertTrue(upgraded.flyway("latest").validateWithResult().validationSuccessful);assertEquals(0,upgraded.flyway("latest").migrate().migrationsExecuted);
        var fresh=PostgresTestcontainersSupport.database(container);
        org.flywaydb.core.Flyway.configure().configuration(fresh.flyway("latest",realm).getConfiguration()).group(true).load().migrate();
        apply(fresh);assertEquals(before,history(fresh));
    }
}
