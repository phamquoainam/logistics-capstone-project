package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Fresh and genuine populated V83 -> V84, no business seed or activation. */
final class LinehaulRoutedReceivingSchemaPostgresCases {
    private static final Set<String> HELPERS=Set.of("linehaul_receiving_trip_versioned","linehaul_receiving_workspace_versioned","linehaul_validate_receiving_command_versioned","linehaul_receiving_record_cases_versioned","linehaul_receiving_read_versioned","linehaul_receiving_command_versioned","linehaul_complete_receiving_versioned");
    private static Map<String,String> map(Connection c,String sql)throws Exception{var values=new TreeMap<String,String>();try(var s=c.createStatement();var rows=s.executeQuery(sql)){while(rows.next())assertNull(values.put(rows.getString(1),rows.getString(2)));}return values;}
    private static Map<String,String> definitions(Connection c)throws Exception{return map(c,"SELECT p.oid::text,md5(pg_get_functiondef(p.oid))FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema'AND p.prokind IN('f','p')");}
    private static Map<String,String> schema(Connection c)throws Exception{return map(c,"SELECT 'c:'||k.oid,k.conrelid::text||':'||pg_get_constraintdef(k.oid)||':'||k.condeferrable||':'||k.condeferred FROM pg_constraint k JOIN pg_namespace n ON n.oid=k.connamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema' UNION ALL SELECT 'a:'||a.attrelid||':'||a.attnum,a.attname||':'||a.atttypid||':'||a.atttypmod||':'||a.attnotnull||':'||a.attidentity::text||':'||a.attgenerated::text FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema'AND a.attnum>0 AND NOT a.attisdropped");}
    static void preflight(PostgreSQLContainer pg)throws Exception{UUID realm=UUID.randomUUID();var db=PostgresTestcontainersSupport.database(pg);db.flyway("83",realm).migrate();upgrade(db,realm);}
    static void upgrade(Database db,UUID realm)throws Exception{
        var previous=db.flyway("83",realm);assertEquals("83",previous.info().current().getVersion().toString());var history=Arrays.stream(previous.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> authority,facts,metadata,definitions;
        try(var c=db.migrationConnection();var q=c.createStatement()){q.execute("SET ROLE "+db.owner());authority=LinehaulRoutedReadPostgresCases.authority(c);facts=LinehaulRoutedReadPostgresCases.facts(c);metadata=schema(c);definitions=definitions(c);}
        var current=db.flyway("84",realm);assertEquals(List.of("84"),Arrays.stream(current.info().pending()).map(m->m.getVersion().toString()).toList());assertEquals(1,current.migrate().migrationsExecuted);current.validate();assertEquals(0,current.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(current.info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var q=c.createStatement()){
            q.execute("SET ROLE "+db.owner());var after=LinehaulRoutedReadPostgresCases.authority(c);var next=definitions(c);var names=map(c,"SELECT p.oid::text,p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch'");var added=new TreeSet<String>();
            try(var p=c.prepareStatement("SELECT p.oid::text,p.proname,p.prosecdef,p.proowner=n.nspowner,has_function_privilege(?::name,p.oid,'EXECUTE'),EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'),o.rolcanlogin OR o.rolsuper OR o.rolcreaterole OR o.rolcreatedb OR o.rolreplication OR o.rolbypassrls FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles o ON o.oid=p.proowner WHERE n.nspname='dispatch'")){
                p.setString(1,db.runtime());try(var rows=p.executeQuery()){while(rows.next())if(HELPERS.contains(rows.getString(2))){assertTrue(added.add(rows.getString(2)));assertFalse(rows.getBoolean(3));assertTrue(rows.getBoolean(4));assertFalse(rows.getBoolean(5));assertFalse(rows.getBoolean(6));assertFalse(rows.getBoolean(7));assertNull(authority.get("f:"+rows.getString(1)));after.remove("f:"+rows.getString(1));next.remove(rows.getString(1));}}
            }
            assertEquals(HELPERS,added);var changed=new TreeSet<String>();assertEquals(definitions.keySet(),next.keySet());for(var e:definitions.entrySet())if(!e.getValue().equals(next.get(e.getKey())))changed.add(names.get(e.getKey()));
            assertEquals(Set.of("linehaul_receiving_read","linehaul_receiving_command","linehaul_complete_receiving"),changed);
            assertEquals(authority,after,"Existing OIDs/owner/ACL/schema/roles/members/defaults unchanged");assertEquals(metadata,schema(c),"Every old column/constraint preserved");assertEquals(facts,LinehaulRoutedReadPostgresCases.facts(c),"Genuine Booking/Parcel/Seal/Trip/reroute/custody/handover/report/receipt/audit history preserved");
        }
    }
    private LinehaulRoutedReceivingSchemaPostgresCases(){}
}
