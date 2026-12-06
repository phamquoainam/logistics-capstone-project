package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.sql.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Fragment compatibility including typed-cause guards: no synthetic confirmations or custody writes. */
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
        var db=PostgresTestcontainersSupport.database(container);db.flyway("72").migrate();
        var history=Arrays.stream(db.flyway("73").info().applied()).map(v->v.getVersion()+":"+v.getChecksum()).toList();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword()));
        try(var c=db.migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+db.owner());var before=inventory(c);
            Map<String,String> oldBodies=new TreeMap<>();
            for(String function:List.of("guard_linehaul_current_holder()","check_linehaul_handover_rows()","network_site_has_open_custody(uuid,uuid,bigint,uuid,text,text)")) {
                try(var rows=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='dispatch."+function+"'::regprocedure")) {
                    assertTrue(rows.next());oldBodies.put(function,rows.getString(1).replace("\r\n","\n"));
                }
            }
            Set<String> tables=new TreeSet<>();
            try(var rows=s.executeQuery("SELECT tablename FROM pg_tables WHERE schemaname='dispatch'")) { while(rows.next())tables.add(rows.getString(1)); }
            String oldIndex;String oldIndexDefinition;
            try(var rows=s.executeQuery("SELECT 'r:'||oid,pg_get_indexdef(oid) FROM pg_class WHERE oid='dispatch.linehaul_courier_operation_key'::regclass")) {
                assertTrue(rows.next());oldIndex=rows.getString(1);oldIndexDefinition=rows.getString(2);
            }
            assertEquals(1,db.flyway("73").migrate().migrationsExecuted,"Exactly forward V73, no fragment application or repair");
            var after=inventory(c);
            String newIndex;
            try(var rows=s.executeQuery("SELECT 'r:'||oid,pg_get_indexdef(oid) FROM pg_class WHERE oid='dispatch.linehaul_courier_operation_key'::regclass")) {
                assertTrue(rows.next());newIndex=rows.getString(1);String definition=rows.getString(2);
                assertTrue(oldIndexDefinition.startsWith("CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt USING btree (actor_id, operation_key)"));
                assertTrue(definition.startsWith("CREATE UNIQUE INDEX linehaul_courier_operation_key ON dispatch.station_command_receipt USING btree (actor_id, operation_key)"));
                for(String operation:List.of("HANDOVER_COURIER_SCAN","HANDOVER_COURIER_CONFIRM","TRANSPORT_DEPART","TRANSPORT_ARRIVE")) {
                    assertTrue(oldIndexDefinition.contains("'"+operation+"'"));assertTrue(definition.contains("'"+operation+"'"));
                }
                for(String operation:List.of("RELEASE_COURIER_SCAN","RELEASE_COURIER_CONFIRM"))assertTrue(definition.contains("'"+operation+"'"));
            }
            before.forEach((key,value)->assertEquals(value,after.get(key.equals(oldIndex)?newIndex:key),key));
            var retained=new TreeSet<>(before.keySet());retained.remove(oldIndex);assertTrue(after.keySet().containsAll(retained));
            try(var rows=s.executeQuery("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND p.proname IN('station_release_admit','station_release_pending_snapshot','station_release_require_movement','delivery_release_ops_read','delivery_release_courier_read')")) {
                assertTrue(rows.next());assertEquals(5,rows.getInt(1));
            }
            for(var entry:oldBodies.entrySet()) {
                String body;
                try(var rows=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid='dispatch."+entry.getKey()+"'::regprocedure")) {
                    assertTrue(rows.next());body=rows.getString(1).replace("\r\n","\n");
                }
                if(entry.getKey().startsWith("guard_linehaul"))
                    assertTrue(body.endsWith(entry.getValue().substring(entry.getValue().indexOf(" IF TG_OP='DELETE'"))),"ORIGINAL_CURRENT_HOLDER_BRANCHES_RETAINED");
                else if(entry.getKey().startsWith("check_linehaul"))
                    assertTrue(body.endsWith(entry.getValue().substring(entry.getValue().indexOf(" IF TG_TABLE_NAME='linehaul_shipment_occurrence'"))),"ORIGINAL_COMPLETION_BRANCHES_RETAINED");
                else {
                    assertTrue(body.contains("IF NOT identity.network_actor_bound"));
                    assertTrue(body.contains("LOCK TABLE dispatch.pilot_custody IN SHARE MODE"));
                    assertTrue(body.contains(entry.getValue().substring(entry.getValue().indexOf(" RETURN EXISTS"),entry.getValue().lastIndexOf(";"))));
                }
            }
            assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'dispatch.station_release_require_movement(uuid,boolean)','EXECUTE')",Boolean.class));
            Set<String> exposed=new TreeSet<>();
            try(var q=c.prepareStatement("SELECT p.oid::regprocedure::text,p.prosecdef,p.proconfig,pg_get_userbyid(p.proowner),has_function_privilege(?,p.oid,'EXECUTE'),EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) acl WHERE acl.grantee=0 AND acl.privilege_type='EXECUTE') FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND (p.proname LIKE 'station_release_%' OR p.proname LIKE 'delivery_release_%' OR p.proname='check_station_release_rows')")) {
                q.setString(1,db.runtime());try(var rows=q.executeQuery()) {int functions=0;while(rows.next()) {
                    functions++;assertEquals(db.owner(),rows.getString(4));assertFalse(rows.getBoolean(6),rows.getString(1));
                    assertTrue(rows.getString(3).contains("search_path=pg_catalog"));
                    if(rows.getBoolean(5)) {assertTrue(rows.getBoolean(2));exposed.add(rows.getString(1));}
                }assertEquals(13,functions);}
            }
            assertEquals(Set.of("dispatch.delivery_release_ops_read(uuid,uuid,bigint,text,uuid,text,jsonb)","dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)",
                "dispatch.delivery_release_ops_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)","dispatch.delivery_release_courier_command(uuid,uuid,bigint,uuid,text,uuid,text,jsonb)"),exposed);
            try(var rows=s.executeQuery("SELECT count(*) FROM pg_attribute WHERE attrelid='dispatch.custody_movement'::regclass AND attname IN('delivery_assignment_id','delivery_assignment_version','release_ops_confirmation_id','release_courier_confirmation_id') AND NOT attisdropped")) {
                assertTrue(rows.next());assertEquals(4,rows.getInt(1));
            }
            try(var rows=s.executeQuery("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conrelid='dispatch.custody_movement'::regclass AND conname='custody_movement_typed_cause'")) {
                assertTrue(rows.next());String definition=rows.getString(1);
                for(String column:List.of("trip_id","trip_version","assignment_id","ops_confirmation_id","driver_confirmation_id","delivery_assignment_version"))
                    assertTrue(definition.contains(column+" IS NOT NULL"),column);
                assertTrue(definition.contains("STATION_DELIVERY_RELEASE"));
            }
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
        var upgraded=Arrays.stream(db.flyway("73").info().applied()).map(v->v.getVersion()+":"+v.getChecksum()).toList();
        assertEquals(history,upgraded.subList(0,history.size()));assertEquals(history.size()+1,upgraded.size());assertTrue(upgraded.getLast().startsWith("73:"));
        assertTrue(db.flyway("73").validateWithResult().validationSuccessful);assertEquals(0,db.flyway("73").migrate().migrationsExecuted);
        var fresh=PostgresTestcontainersSupport.database(container);fresh.flyway("73").migrate();
        assertEquals(upgraded,Arrays.stream(fresh.flyway("73").info().applied()).map(v->v.getVersion()+":"+v.getChecksum()).toList());
        assertTrue(fresh.flyway("73").validateWithResult().validationSuccessful);assertEquals(0,fresh.flyway("73").migrate().migrationsExecuted);
        try(var c=fresh.migrationConnection();var statement=c.createStatement()){
            statement.execute("SET ROLE "+fresh.owner());
            for(String table:List.of("delivery_release_scan","delivery_release_confirmation"))try(var row=statement.executeQuery("SELECT count(*) FROM dispatch."+table)){assertTrue(row.next());assertEquals(0,row.getInt(1));}
            try(var row=statement.executeQuery("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND(p.proname LIKE 'station_release_%' OR p.proname LIKE 'delivery_release_%' OR p.proname='check_station_release_rows')")){assertTrue(row.next());assertEquals(13,row.getInt(1));}
        }
    }
}
