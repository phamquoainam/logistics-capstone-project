package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Fresh and genuine fully-received V84 -> V85; existing function body only. */
final class LinehaulUnfinishedFinalSchemaPostgresCases {
    static void preflight(PostgreSQLContainer pg)throws Exception{
        UUID realm=UUID.randomUUID();var db=PostgresTestcontainersSupport.database(pg);
        db.flyway("84",realm).migrate();upgrade(db,realm);
    }
    static Map<String,String> facts(Connection c)throws Exception{
        var values=LinehaulRoutedReadPostgresCases.facts(c);
        for(String table:List.of("dispatch.linehaul_receiving_scan","dispatch.linehaul_receiving_item","dispatch.linehaul_receiving_discrepancy")){
            try(var s=c.createStatement();var rows=s.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY')FROM "+table+" t")){
                assertTrue(rows.next());assertNull(values.put(table,rows.getString(1)));
            }
        }return values;
    }
    static void upgrade(Database db,UUID realm)throws Exception{
        var old=db.flyway("84",realm);assertEquals("84",old.info().current().getVersion().toString());
        var history=Arrays.stream(old.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> authority,business,metadata,definitions;String guard;
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());authority=LinehaulRoutedReadPostgresCases.authority(c);business=facts(c);
            metadata=LinehaulRoutedReceivingSchemaPostgresCases.schema(c);definitions=LinehaulRoutedReceivingSchemaPostgresCases.definitions(c);
            try(var rows=s.executeQuery("SELECT 'dispatch.network_site_has_open_custody(uuid,uuid,bigint,uuid,text,text)'::regprocedure::oid::text")){assertTrue(rows.next());guard=rows.getString(1);assertTrue(definitions.containsKey(guard));}
        }
        var next=db.flyway("85",realm);assertEquals(List.of("85"),Arrays.stream(next.info().pending()).map(m->m.getVersion().toString()).toList());
        assertEquals(1,next.migrate().migrationsExecuted);next.validate();assertEquals(0,next.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(next.info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());var current=LinehaulRoutedReceivingSchemaPostgresCases.definitions(c);
            assertEquals(definitions.keySet(),current.keySet(),"No added/removed function or signature");
            var changed=new TreeSet<String>();for(var entry:definitions.entrySet())if(!entry.getValue().equals(current.get(entry.getKey())))changed.add(entry.getKey());
            assertEquals(Set.of(guard),changed,"Only existing network custody guard body changes");
            // PL/pgSQL lazily plans RETURN SQL. Bind its actual catalog query now,
            // without running a privileged command or inventing an actor/session.
            try(var rows=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid="+guard+"::oid")){
                assertTrue(rows.next());String body=rows.getString(1).replace("\r\n","\n");
                int start=body.indexOf(" RETURN EXISTS(");int end=body.lastIndexOf(";\nEND");
                assertTrue(start>=0&&end>start);
                String query=body.substring(start+8,end).replace("p_code","'UNFINISHED_FINAL_SCHEMA_PROBE'");
                try(var explain=c.createStatement();var plan=explain.executeQuery("EXPLAIN SELECT "+query)){assertTrue(plan.next());}
            }
            assertEquals(authority,LinehaulRoutedReadPostgresCases.authority(c),"Every OID/owner/ACL/security/search_path/schema/role/membership/default preserved");
            assertEquals(metadata,LinehaulRoutedReceivingSchemaPostgresCases.schema(c),"Every column and constraint preserved");
            assertEquals(business,facts(c),"All genuine Booking/route/Trip/Parcel/custody/scan/receipt/discrepancy/audit facts preserved");
        }
        System.out.println("UNFINISHED_CARRIER_FINAL_V84_TO_V85_ONLY_EXISTING_GUARD_CHANGED_PASS");
    }
    private LinehaulUnfinishedFinalSchemaPostgresCases(){}
}
