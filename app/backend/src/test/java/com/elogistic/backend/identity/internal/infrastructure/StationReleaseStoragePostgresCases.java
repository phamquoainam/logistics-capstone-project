package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Fragment compatibility only: no native scans, confirmations or custody writes. */
final class StationReleaseStoragePostgresCases {
    private static Map<String,String> inventory(Connection c)throws Exception {
        var result=new TreeMap<String,String>();
        try(var s=c.createStatement();var rows=s.executeQuery("""
            SELECT 'r:'||c.oid,coalesce(c.relacl::text,'')||':'||c.relowner
            FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
            WHERE n.nspname IN('identity','orders','dispatch')
            UNION ALL SELECT 'f:'||p.oid,coalesce(p.proacl::text,'')||':'||p.proowner
            FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
            WHERE n.nspname IN('identity','orders','dispatch')
            UNION ALL SELECT 'n:'||n.oid,coalesce(n.nspacl::text,'')||':'||n.nspowner
            FROM pg_namespace n WHERE n.nspname IN('identity','orders','dispatch')
            """)) { while(rows.next())result.put(rows.getString(1),rows.getString(2)); }
        return result;
    }
    static void verify(PostgreSQLContainer container)throws Exception {
        var db=PostgresTestcontainersSupport.database(container);db.flyway("latest").migrate();
        var history=Arrays.stream(db.flyway("latest").info().applied()).map(v->v.getVersion()+":"+v.getChecksum()).toList();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
        try(var c=db.migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());var before=inventory(c);
            Set<String> tables=new TreeSet<>();
            try(var rows=s.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname='dispatch'")) { while(rows.next())tables.add(rows.getString(1)); }
            c.setAutoCommit(false);
            s.execute(Files.readString(Path.of("../../contracts/station-delivery-release/private-storage.sql")).replace("${runtimeRole}",db.runtime()));
            c.commit();var after=inventory(c);
            before.forEach((key,value)->assertEquals(value,after.get(key),key));
            assertEquals(before.keySet().stream().filter(k->k.startsWith("f:")||k.startsWith("n:")).toList(),after.keySet().stream().filter(k->k.startsWith("f:")||k.startsWith("n:")).toList());
            Set<String> added=new TreeSet<>();
            try(var rows=s.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname='dispatch'")) { while(rows.next())if(!tables.contains(rows.getString(1)))added.add(rows.getString(1)); }
            assertEquals(Set.of("delivery_release_scan","delivery_release_confirmation"),added);
            for(var table:added) {
                String name="dispatch."+table;
                assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,?,'SELECT,INSERT,UPDATE,DELETE,TRUNCATE,REFERENCES,TRIGGER')",Boolean.class,name));
                assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT count(*) FROM "+name,Integer.class));
                var denied=assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.update("INSERT INTO "+name+" DEFAULT VALUES"));
                assertInstanceOf(SQLException.class,denied.getMostSpecificCause());assertEquals("42501",((SQLException)denied.getMostSpecificCause()).getSQLState());
                try(var rows=s.executeQuery("SELECT count(*) FROM "+name)) { assertTrue(rows.next());assertEquals(0,rows.getInt(1)); }
                try(var q=c.prepareStatement("SELECT count(*) FROM pg_trigger WHERE tgrelid=?::regclass AND NOT tgisinternal AND (tgtype&24)=24")) {
                    q.setString(1,name);try(var rows=q.executeQuery()){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
                }
                try(var q=c.prepareStatement("SELECT count(*) FROM pg_constraint WHERE conrelid=?::regclass AND confrelid='dispatch.station_command_receipt'::regclass AND contype='f' AND condeferrable AND condeferred")) {
                    q.setString(1,name);try(var rows=q.executeQuery()){assertTrue(rows.next());assertEquals(1,rows.getInt(1));}
                }
            }
            try(var rows=s.executeQuery("SELECT count(*) FROM dispatch.custody_movement")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
        }
        assertEquals(history,Arrays.stream(db.flyway("latest").info().applied()).map(v->v.getVersion()+":"+v.getChecksum()).toList());
        assertTrue(db.flyway("latest").validateWithResult().validationSuccessful);
    }
}
