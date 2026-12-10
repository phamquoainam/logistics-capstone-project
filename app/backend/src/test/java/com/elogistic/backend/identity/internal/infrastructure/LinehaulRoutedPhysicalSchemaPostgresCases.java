package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport.Database;
import java.sql.*;
import java.util.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Empty and genuine fully-received V85 -> V86, one existing read body only. */
final class LinehaulRoutedPhysicalSchemaPostgresCases {
    static void preflight(PostgreSQLContainer pg)throws Exception{
        UUID realm=UUID.randomUUID();var db=PostgresTestcontainersSupport.database(pg);db.flyway("85",realm).migrate();upgrade(db,realm);
    }
    static void upgrade(Database db,UUID realm)throws Exception{
        var old=db.flyway("85",realm);assertEquals("85",old.info().current().getVersion().toString());
        var history=Arrays.stream(old.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        Map<String,String> authority,business,metadata,definitions;String reader;
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());authority=LinehaulRoutedReadPostgresCases.authority(c);business=LinehaulUnfinishedFinalSchemaPostgresCases.facts(c);
            metadata=LinehaulRoutedReceivingSchemaPostgresCases.schema(c);definitions=LinehaulRoutedReceivingSchemaPostgresCases.definitions(c);
            try(var rows=s.executeQuery("SELECT 'dispatch.destination_delivery_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure::oid::text")){assertTrue(rows.next());reader=rows.getString(1);assertTrue(definitions.containsKey(reader));}
        }
        var next=db.flyway("86",realm);assertEquals(List.of("86"),Arrays.stream(next.info().pending()).map(m->m.getVersion().toString()).toList());
        assertEquals(1,next.migrate().migrationsExecuted);next.validate();assertEquals(0,next.migrate().migrationsExecuted);
        assertEquals(history,Arrays.stream(next.info().applied()).limit(history.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());
        try(var c=db.migrationConnection();var s=c.createStatement()){
            s.execute("SET ROLE "+db.owner());var current=LinehaulRoutedReceivingSchemaPostgresCases.definitions(c);assertEquals(definitions.keySet(),current.keySet());
            var changed=new TreeSet<String>();for(var entry:definitions.entrySet())if(!entry.getValue().equals(current.get(entry.getKey())))changed.add(entry.getKey());
            assertEquals(Set.of(reader),changed,"Only existing physical read body changes");
            assertEquals(authority,LinehaulRoutedReadPostgresCases.authority(c),"All OIDs/owners/ACL/security/search_path/schema/roles/members/defaults preserved");
            assertEquals(metadata,LinehaulRoutedReceivingSchemaPostgresCases.schema(c),"All columns/constraints preserved");
            assertEquals(business,LinehaulUnfinishedFinalSchemaPostgresCases.facts(c),"All genuine route/custody/receiving/commercial/receipt/audit facts preserved");
            // Bind the actual loop query without executing a fake actor command.
            try(var rows=s.executeQuery("SELECT prosrc FROM pg_proc WHERE oid="+reader+"::oid")){
                assertTrue(rows.next());String body=rows.getString(1);String marker="  FOR chain IN ";int start=body.indexOf(marker),end=body.indexOf(" LOOP",start);
                assertTrue(start>=0&&end>start);
                String query=body.substring(start+marker.length(),end).replace("c.parcel_id","'00000000-0000-4000-8000-000000000001'::UUID").replace("c.custody_version","1");
                try(var explain=c.createStatement();var plan=explain.executeQuery("EXPLAIN "+query)){assertTrue(plan.next());}
            }
        }
        System.out.println("ROUTED_PHYSICAL_V85_TO_V86_ONLY_EXISTING_READ_CHANGED_PASS");
    }
    private LinehaulRoutedPhysicalSchemaPostgresCases(){}
}
