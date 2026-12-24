package com.elogistic.backend.workflow.internal.web;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.testsupport.*;
import com.elogistic.backend.orders.api.*;
import com.elogistic.backend.orders.internal.infrastructure.*;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Owned PG18 migration/domain fixtures, not genuine Identity/browser acceptance. */
public final class PublicTrackingReferencePostgresCases {
    private final PostgreSQLContainer pg;
    public PublicTrackingReferencePostgresCases(PostgreSQLContainer pg){this.pg=pg;}
    private static String hash(String value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
    private static String businessHash(AdminDashboardPostgresCases f)throws Exception{
        StringBuilder all=new StringBuilder();
        for(String table:List.of("orders.pilot_shipment","orders.pilot_parcel","orders.pilot_booking_receipt","orders.shipping_draft","orders.shipping_draft_version","pricing.pilot_quote","finance.pilot_shipping_obligation")) {
            String row="(to_jsonb(t)-'public_tracking_reference')";
            if(table.equals("pricing.pilot_quote")) {
                assertTrue(f.jdbc.queryForObject("SELECT NOT EXISTS(SELECT FROM pricing.pilot_quote t WHERE "
                    +"coalesce(to_jsonb(t)->'pickup_selection','null'::jsonb)<>'null'::jsonb OR "
                    +"coalesce(to_jsonb(t)->'cod_selection','null'::jsonb)<>'null'::jsonb)",Boolean.class));
                row="("+row+"-'pickup_selection'-'cod_selection')";
            }
            all.append(f.jdbc.queryForObject("SELECT coalesce(jsonb_agg("+row+" ORDER BY "+row+"::text)::text,'[]') FROM "+table+" t",String.class));
        }
        return hash(all.toString());
    }
    public void freshUpgradeBackfillImmutablePrivilegesCollisionAndReplay()throws Exception{
        var fresh=PostgresTestcontainersSupport.database(pg);
        try{
            fresh.flyway("latest").migrate();assertTrue(fresh.flyway("latest").validateWithResult().validationSuccessful);
            try(var c=fresh.runtimeConnection();var q=c.createStatement();var rows=q.executeQuery("SELECT has_column_privilege(current_user,'orders.pilot_shipment','public_tracking_reference','SELECT'),has_column_privilege(current_user,'orders.pilot_shipment','public_tracking_reference','INSERT'),has_table_privilege(current_user,'orders.pilot_shipment','UPDATE')")){
                assertTrue(rows.next());assertTrue(rows.getBoolean(1));assertTrue(rows.getBoolean(2));assertFalse(rows.getBoolean(3));
            }
        }finally{OwnedTestDatabase.release(fresh);}
        var handle=PostgresTestcontainersSupport.database(pg);
        try(var f=new AdminDashboardPostgresCases(handle,UUID.randomUUID())){
            // Own reference upgrade begins after the coordinated approved V61.
            f.db.flyway("61",f.REALM).migrate();var owner=f.customer();
            var original=f.book(owner,2,Clock.systemUTC());String before=businessHash(f);
            String acl=f.jdbc.queryForObject("SELECT coalesce(relacl::text,'') FROM pg_class WHERE oid='orders.pilot_shipment'::regclass",String.class);
            assertEquals(ReviewedMigrationBaseline.pendingAfter("61"),f.db.flyway("latest",f.REALM).migrate().migrationsExecuted);
            assertEquals(before,businessHash(f));
            assertEquals(acl,f.jdbc.queryForObject("SELECT coalesce(relacl::text,'') FROM pg_class WHERE oid='orders.pilot_shipment'::regclass",String.class));
            String reference=f.jdbc.queryForObject("SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=?",String.class,original.id());
            assertTrue(reference.matches("APT-[0-9a-f]{64}"));assertFalse(reference.contains(original.id().toString().replace("-","")));
            String defaultExpression=f.jdbc.queryForObject("SELECT pg_get_expr(adbin,adrelid) FROM pg_attrdef WHERE adrelid='orders.pilot_shipment'::regclass AND adnum=(SELECT attnum FROM pg_attribute WHERE attrelid='orders.pilot_shipment'::regclass AND attname='public_tracking_reference')",String.class);
            assertEquals(2,defaultExpression.split("gen_random_uuid",-1).length-1);
            var handling=new JdbcPilotHandling(f.source,true,"TEST");var tracking=new JdbcPublicShipmentTracking(f.source,handling,true);
            var read=new TransactionTemplate(new DataSourceTransactionManager(f.source));read.setReadOnly(true);
            assertEquals(PublicShipmentTracking.Progress.BOOKED,read.execute(s->tracking.lookup(reference)).progress());
            var changed=assertThrows(java.sql.SQLException.class,()->f.db.ownerExecute("UPDATE orders.pilot_shipment SET public_tracking_reference='APT-"+"b".repeat(64)+"' WHERE id='"+original.id()+"'"));assertEquals("23514",changed.getSQLState());
            try{
                // Owned isolated fixture fault injection: a collision must roll back
                // the actual Quote/Booking/Finance transaction, never overwrite a code.
                f.db.ownerExecute("ALTER TABLE orders.pilot_shipment ALTER COLUMN public_tracking_reference SET DEFAULT '"+reference+"'");
                String collisionBefore=businessHash(f);assertThrows(RuntimeException.class,()->f.book(owner,1,Clock.systemUTC()));assertEquals(collisionBefore,businessHash(f));
            }finally{f.db.ownerExecute("ALTER TABLE orders.pilot_shipment ALTER COLUMN public_tracking_reference SET DEFAULT ("+defaultExpression+")");}
            var next=f.book(owner,1,Clock.systemUTC());String nextReference=f.jdbc.queryForObject("SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=?",String.class,next.id());assertNotEquals(reference,nextReference);
            UUID key=f.jdbc.queryForObject("SELECT operation_key FROM orders.pilot_booking_receipt WHERE shipment_id=?",UUID.class,original.id());
            var write=new TransactionTemplate(new DataSourceTransactionManager(f.source));
            var bookings=new com.elogistic.backend.orders.internal.application.PilotBookingApplication(new JdbcShippingDraftStore(f.source),new JdbcPilotShipmentStore(f.source),Clock.systemUTC(),true);
            assertEquals(original.id(),write.execute(s->bookings.replay(new AdminDashboardPostgresCases.PreparationAccess(owner,UUID.randomUUID()),original.draftId(),original.draftVersion(),original.quote().id(),key)).orElseThrow().id());
            f.accept(original);assertEquals(PublicShipmentTracking.Progress.AT_STATION,read.execute(s->tracking.lookup(reference)).progress());
            // Owning SQL/physical read-only integration with an explicit retained
            // source fixture, not genuine Dispatch/Mobile/public runtime proof.
            var event=new com.elogistic.backend.dispatch.api.LinehaulOccurrences.Occurrence(UUID.randomUUID(),1,original.id(),List.of(original.parcels().getFirst().id()),com.elogistic.backend.dispatch.api.LinehaulOccurrences.Type.HANDOVER_CONFIRMED,Instant.now().plusSeconds(1),"PRIVATE-FIXTURE-SITE",UUID.randomUUID(),UUID.randomUUID());
            var terminal=java.util.stream.LongStream.rangeClosed(1,50).mapToObj(n->new com.elogistic.backend.dispatch.api.LinehaulOccurrences.Occurrence(UUID.randomUUID(),n,original.id(),event.parcelIds(),event.type(),event.occurredAt().plusNanos(n),event.siteCode(),event.tripId(),UUID.randomUUID())).toList();
            var retained=new com.elogistic.backend.dispatch.api.LinehaulOccurrences(){
                public Page read(long after,int limit){throw new AssertionError("NO_GLOBAL_PUBLIC_SCAN");}
                public Optional<Occurrence> find(UUID id){throw new AssertionError("NO_PER_EVENT_PUBLIC_LOOKUP");}
                public Page forShipment(UUID shipment,long after,int limit){assertEquals(original.id(),shipment);assertEquals(0,after);assertEquals(50,limit);return new Page(terminal,null);}
            };
            var projection=new com.elogistic.backend.workflow.internal.PublicLinehaulMilestones(f.source,retained);
            var publicManager=new DataSourceTransactionManager(f.source);publicManager.setEnforceReadOnly(true);
            var publicRead=new TransactionTemplate(publicManager);publicRead.setReadOnly(true);publicRead.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
            String stable=businessHash(f);
            var coarse=publicRead.execute(status->{assertEquals("on",f.jdbc.queryForObject("SHOW transaction_read_only",String.class));return tracking.lookup(reference,projection);});
            assertEquals("PUBLIC_TRACKING_2",coarse.schemaVersion());assertEquals(PublicShipmentTracking.Progress.HANDOVER_RECORDED,coarse.progress());
            String json=tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(coarse);
            for(String privateValue:List.of(original.id().toString(),event.id().toString(),event.siteCode(),event.tripId().toString(),"parcelIds","POD","IN_TRANSIT","DELIVERED"))assertFalse(json.contains(privateValue));
            var denied=assertThrows(org.springframework.dao.DataAccessException.class,()->publicRead.execute(status->tracking.lookup(reference,(resource,shipment,parcels,at)->{
                f.jdbc.update("INSERT INTO orders.pilot_shipment SELECT * FROM orders.pilot_shipment WHERE id=?",original.id());return List.of();
            })));
            Throwable cause=denied;while(cause.getCause()!=null)cause=cause.getCause();assertInstanceOf(java.sql.SQLException.class,cause);assertEquals("25006",((java.sql.SQLException)cause).getSQLState());
            assertEquals(stable,businessHash(f));
            assertEquals(reference,f.jdbc.queryForObject("SELECT public_tracking_reference FROM orders.pilot_shipment WHERE id=?",String.class,original.id()));
            assertEquals(0,f.db.flyway("latest",f.REALM).migrate().migrationsExecuted);assertTrue(f.db.flyway("latest",f.REALM).validateWithResult().validationSuccessful);
        }finally{OwnedTestDatabase.release(handle);}
    }
}
