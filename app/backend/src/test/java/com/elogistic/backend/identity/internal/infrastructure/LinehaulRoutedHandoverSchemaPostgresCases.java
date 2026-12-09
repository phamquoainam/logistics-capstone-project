package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Populated genuine V81->V82 upgrade; no fixture-created business facts or authority. */
final class LinehaulRoutedHandoverSchemaPostgresCases {
    private static final Set<String> HELPERS=Set.of("linehaul_handover_route_matches","linehaul_handover_only_reroutes_between","linehaul_handover_effective_destination","linehaul_handover_effective_route_current","linehaul_handover_courier_allowed_versioned","linehaul_handover_trip_versioned","linehaul_handover_validate_versioned","linehaul_handover_origin_source_versioned","linehaul_handover_current_source_versioned","linehaul_handover_workspace_versioned","linehaul_handover_read_versioned","linehaul_verify_handover_confirmation_versioned","linehaul_handover_command_versioned","linehaul_complete_handover_versioned");
    private record Unique(String table,String name,String index,List<String> columns){}
    private static Map<String,String> map(Connection c,String sql)throws Exception{
        var result=new TreeMap<String,String>();try(var s=c.createStatement();var rows=s.executeQuery(sql)){while(rows.next())assertNull(result.put(rows.getString(1),rows.getString(2)));}return result;
    }
    private static List<Unique> uniques(Connection c)throws Exception{
        var result=new ArrayList<Unique>();try(var s=c.createStatement();var rows=s.executeQuery("SELECT t.relname,k.conname,k.conindid::text,array_to_string(ARRAY(SELECT a.attname FROM unnest(k.conkey)WITH ORDINALITY u(id,n)JOIN pg_attribute a ON a.attrelid=t.oid AND a.attnum=u.id ORDER BY u.n),',') FROM pg_constraint k JOIN pg_class t ON t.oid=k.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='dispatch'AND t.relname IN('linehaul_handover_scan','linehaul_handover_confirmation')AND k.contype='u'ORDER BY t.relname")){
            while(rows.next())result.add(new Unique(rows.getString(1),rows.getString(2),rows.getString(3),List.of(rows.getString(4).split(","))));
        }assertEquals(2,result.size());return result;
    }
    private static Map<String,String> columns(Connection c)throws Exception{return map(c,"SELECT a.attrelid||':'||a.attnum,a.attname||':'||a.atttypid||':'||a.atttypmod||':'||a.attnotnull||':'||a.attidentity::text||':'||a.attgenerated::text FROM pg_attribute a JOIN pg_class t ON t.oid=a.attrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema'AND t.relkind IN('r','p','v','m')AND a.attnum>0 AND NOT a.attisdropped");}
    private static Map<String,String> constraints(Connection c)throws Exception{return map(c,"SELECT k.conrelid||':'||k.conname,pg_get_constraintdef(k.oid)||':'||k.convalidated||':'||k.condeferrable||':'||k.condeferred FROM pg_constraint k JOIN pg_namespace n ON n.oid=k.connamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema'");}
    private static Map<String,String> definitions(Connection c)throws Exception{return map(c,"SELECT p.oid::text,md5(pg_get_functiondef(p.oid))FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT LIKE 'pg_%'AND n.nspname<>'information_schema'AND p.prokind IN('f','p')");}
    static void upgrade(Database db,UUID realm)throws Exception{
        var before=db.flyway("81",realm);assertEquals("81",before.info().current().getVersion().toString());var history=Arrays.stream(before.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> authority,facts,attributes,rules,definitions;List<Unique> old;
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());authority=LinehaulRoutedReadPostgresCases.authority(c);facts=LinehaulRoutedReadPostgresCases.facts(c);attributes=columns(c);rules=constraints(c);definitions=definitions(c);old=uniques(c);
            for(var u:old){authority.remove("r:"+u.index());if(u.table().equals("linehaul_handover_scan"))assertEquals(List.of("assignment_id","actor_id","session_id","kind","scan_value"),u.columns());else assertEquals(List.of("assignment_id","actor_id","session_id","side"),u.columns());}
            for(var u:old)rules.keySet().removeIf(k->k.endsWith(":"+u.name()));
        }
        var current=db.flyway("82",realm);assertEquals(List.of("82"),Arrays.stream(current.info().pending()).map(m->m.getVersion().toString()).toList());assertEquals(1,current.migrate().migrationsExecuted);current.validate();assertEquals(0,current.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(current.info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());var after=LinehaulRoutedReadPostgresCases.authority(c);var newDefinitions=definitions(c);var additions=new TreeSet<String>();
            try(var q=c.prepareStatement("SELECT p.oid::text,p.proname,p.prosecdef,p.proowner=n.nspowner,has_function_privilege(?::name,p.oid,'EXECUTE'),EXISTS(SELECT 1 FROM aclexplode(coalesce(p.proacl,acldefault('f',p.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE'),o.rolcanlogin OR o.rolsuper OR o.rolcreaterole OR o.rolcreatedb OR o.rolreplication OR o.rolbypassrls FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace JOIN pg_roles o ON o.oid=p.proowner WHERE n.nspname='dispatch'")){
                q.setString(1,db.runtime());try(var rows=q.executeQuery()){while(rows.next())if(HELPERS.contains(rows.getString(2))){assertTrue(additions.add(rows.getString(2)));assertFalse(rows.getBoolean(3));assertTrue(rows.getBoolean(4));assertFalse(rows.getBoolean(5));assertFalse(rows.getBoolean(6));assertFalse(rows.getBoolean(7));assertNull(authority.get("f:"+rows.getString(1)));after.remove("f:"+rows.getString(1));newDefinitions.remove(rows.getString(1));}}
            }assertEquals(HELPERS,additions);
            var changed=new TreeSet<String>();var names=map(c,"SELECT p.oid::text,p.proname FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch'");
            assertEquals(definitions.keySet(),newDefinitions.keySet());for(var entry:definitions.entrySet())if(!entry.getValue().equals(newDefinitions.get(entry.getKey())))changed.add(names.get(entry.getKey()));
            assertEquals(Set.of("linehaul_handover_read","linehaul_handover_command","linehaul_complete_handover"),changed);
            var constraints=constraints(c);for(var u:uniques(c)){
                var original=old.stream().filter(v->v.table().equals(u.table())).findFirst().orElseThrow();var expected=new ArrayList<>(original.columns());expected.add("trip_version");assertEquals(expected,u.columns());
                assertEquals(u.table().equals("linehaul_handover_scan")?"linehaul_scan_trip_revision_identity":"linehaul_confirmation_trip_revision_identity",u.name());after.remove("r:"+u.index());constraints.keySet().removeIf(k->k.endsWith(":"+u.name()));
            }
            assertEquals(authority,after,"Existing function/relation/schema OIDs owner ACL roles memberships defaults preserved outside two replaced unique indexes");assertEquals(attributes,columns(c));assertEquals(rules,constraints,"All other constraints retained");
            assertEquals(facts,LinehaulRoutedReadPostgresCases.facts(c),"Genuine Booking/Seal/Trip/custody/old scan confirmation receipt audit occurrence rows preserved");
        }
    }
    private LinehaulRoutedHandoverSchemaPostgresCases(){}
}
