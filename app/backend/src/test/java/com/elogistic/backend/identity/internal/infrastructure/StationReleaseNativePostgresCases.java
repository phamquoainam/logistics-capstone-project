package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.orders.api.StationParcelReads;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine native SQL/persistence after original Booking/two physical legs.
 * Token verification, scans and manual attestations are explicit component inputs,
 * not HTTP/Camera/Mobile/shared-target acceptance. */
final class StationReleaseNativePostgresCases {
    interface Call { String run(UUID key,String operation,String command,Runnable afterWrite); }
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static String command(UUID assignment,StationParcelReads.Label label,Boolean checked) {
        var values=new LinkedHashMap<String,Object>();
        values.put("assignmentId",assignment);values.put("expectedVersion",1);
        values.put("barcode",label==null?null:label.barcode());values.put("parcelId",label==null?null:label.parcelId());
        values.put("shipmentId",label==null?null:label.shipmentId());values.put("loadChecked",checked);
        return JSON.writeValueAsString(values);
    }
    static String scalar(AdminOnboardingPostgresFixture fixture,String sql)throws Exception {
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+fixture.database().owner());try(var row=s.executeQuery(sql)){assertTrue(row.next());return row.getString(1);}
        }
    }
    static Map<String,String> immutable(AdminOnboardingPostgresFixture fixture)throws Exception {
        var result=new TreeMap<String,String>();
        // Include all genuine Business quote/contract/organization/obligation
        // tables as well as Personal facts, using catalog names only. No write.
        try(var c=fixture.database().migrationConnection();var s=c.createStatement()) {
            s.execute("SET ROLE "+fixture.database().owner());var tables=new ArrayList<String[]>();
            try(var rows=s.executeQuery("SELECT quote_ident(n.nspname)||'.'||quote_ident(t.relname),quote_ident(owner.rolname),owner.rolcanlogin FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace JOIN pg_roles owner ON owner.oid=t.relowner WHERE n.nspname IN('orders','pricing','finance','merchant') AND t.relkind IN('r','p') ORDER BY n.nspname,t.relname")) {
                while(rows.next()){assertFalse(rows.getBoolean(3));tables.add(new String[]{rows.getString(1),rows.getString(2)});}
            }
            for(var table:tables) {
                // Existing migration-owned observer only: adopt the exact
                // existing NOLOGIN table owner. Never grant Runtime access.
                s.execute("SET ROLE "+table[1]);
                try(var rows=s.executeQuery("SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table[0]+" t")) {
                    assertTrue(rows.next());result.put("commercial:"+table[0],rows.getString(1));
                }
            }
            s.execute("SET ROLE "+fixture.database().owner());
        }
        for(String table:List.of("pricing.pilot_quote","orders.pilot_shipment","orders.pilot_parcel","orders.pilot_tracking_event","orders.pilot_parcel_event",
            "finance.pilot_shipping_obligation","dispatch.station_manifest","dispatch.station_manifest_revision","dispatch.station_manifest_item","dispatch.station_manifest_seal",
            "dispatch.linehaul_trip","dispatch.linehaul_trip_revision","dispatch.linehaul_trip_assignment","dispatch.linehaul_shipment_occurrence","orders.terminal_delivery_revision","dispatch.delivery_assignment","dispatch.delivery_assignment_item","dispatch.delivery_assignment_revision"))
            result.put(table,scalar(fixture,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        result.put("originalIntake",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t)-ARRAY['current_holder_kind','current_site_code','current_courier_id','custody_version','current_movement_id'] ORDER BY t.parcel_id)::text) FROM dispatch.pilot_custody t"));
        result.put("priorMovements",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY id)::text) FROM dispatch.custody_movement t WHERE movement_kind<>'STATION_DELIVERY_RELEASE'"));
        result.put("priorMovementItems",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY movement_id,parcel_id)::text) FROM dispatch.custody_movement_item t WHERE movement_id IN(SELECT id FROM dispatch.custody_movement WHERE movement_kind<>'STATION_DELIVERY_RELEASE')"));
        result.put("priorReceipts",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY actor_id,site_id,operation_key)::text) FROM dispatch.station_command_receipt t WHERE operation NOT LIKE 'RELEASE_%'"));
        result.put("priorAudit",scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY id)::text) FROM dispatch.station_command_audit t WHERE operation NOT LIKE 'RELEASE_%'"));
        return result;
    }
    static String mutableDigest(AdminOnboardingPostgresFixture fixture)throws Exception {
        var values=new TreeMap<String,String>();
        for(String table:List.of("dispatch.pilot_custody","dispatch.custody_movement","dispatch.custody_movement_item","dispatch.delivery_release_scan","dispatch.delivery_release_confirmation","dispatch.station_command_receipt","dispatch.station_command_audit"))
            values.put(table,scalar(fixture,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY to_jsonb(t)::text)::text),'EMPTY') FROM "+table+" t"));
        if(!"".equals(scalar(fixture,"SELECT coalesce(to_regclass('orders.failed_delivery_source')::text,'')")))
            values.put("orders.failed_delivery_source",scalar(fixture,"SELECT coalesce(md5(jsonb_agg(to_jsonb(t) ORDER BY id)::text),'EMPTY') FROM orders.failed_delivery_source t"));
        return values.toString();
    }
    static void verify(AdminOnboardingPostgresFixture fixture,JdbcTemplate jdbc,UUID assignment,UUID courier,List<StationParcelReads.Label> labels,Call ops,Call driver,Call foreign)throws Exception {
        assertEquals(2,labels.size());var unchanged=immutable(fixture);
        String heldBefore=scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t");
        long movementBefore=Long.parseLong(scalar(fixture,"SELECT count(*) FROM dispatch.custody_movement"));
        String confirm=command(assignment,null,true);String original=mutableDigest(fixture);
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"CONFIRM",confirm,null));
        assertThrows(org.springframework.dao.DataAccessException.class,()->driver.run(UUID.randomUUID(),"CONFIRM",confirm,null));
        assertThrows(org.springframework.dao.DataAccessException.class,()->foreign.run(UUID.randomUUID(),"SCAN",command(assignment,labels.getFirst(),null),null));
        String malformed=command(assignment,labels.getFirst(),null).replace(labels.getFirst().barcode(),labels.getLast().barcode());
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"SCAN",malformed,null));
        assertEquals(original,mutableDigest(fixture));
        UUID scanKey=UUID.randomUUID();String firstCommand=command(assignment,labels.getFirst(),null);
        var first=JSON.readTree(ops.run(scanKey,"SCAN",firstCommand,null));
        assertFalse(first.get("result").get("receipt").get("replayed").asBoolean());
        String firstDigest=mutableDigest(fixture);
        assertTrue(JSON.readTree(ops.run(scanKey,"SCAN",firstCommand,null)).get("result").get("receipt").get("replayed").asBoolean());
        assertEquals(firstDigest,mutableDigest(fixture));
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(scanKey,"SCAN",command(assignment,labels.getLast(),null),null));
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"SCAN",firstCommand,null));
        // CUR-03-N04: two authenticated Couriers submit the same label for the same load.
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CyclicBarrier(2);
            var own = pool.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return driver.run(UUID.randomUUID(), "SCAN", firstCommand, null);
            });
            var denied = pool.submit(() -> {
                ready.await(10, TimeUnit.SECONDS);
                return assertThrows(org.springframework.dao.DataAccessException.class,
                        () -> foreign.run(UUID.randomUUID(), "SCAN", firstCommand, null));
            });
            var receipt = JSON.readTree(own.get(30, TimeUnit.SECONDS)).get("result").get("receipt");
            assertFalse(receipt.get("replayed").asBoolean());
            var failure = assertInstanceOf(SQLException.class, denied.get(30, TimeUnit.SECONDS).getMostSpecificCause());
            assertEquals("23514", failure.getSQLState());
            assertTrue(failure.getMessage().contains("RESOURCE_NOT_FOUND"));
        }
        assertEquals(courier.toString(), scalar(fixture,
                "SELECT string_agg(actor_id::text, ',') FROM dispatch.delivery_release_scan WHERE side='COURIER'"
                + " AND assignment_id='" + assignment + "' AND parcel_id='" + labels.getFirst().parcelId() + "'"));
        assertThrows(org.springframework.dao.DataAccessException.class,()->driver.run(UUID.randomUUID(),"CONFIRM",confirm,null));
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"CONFIRM",confirm,null));
        assertEquals(heldBefore,scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t"));
        for(var label:labels.subList(1,labels.size())) {
            ops.run(UUID.randomUUID(),"SCAN",command(assignment,label,null),null);
            driver.run(UUID.randomUUID(),"SCAN",command(assignment,label,null),null);
        }
        assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"CONFIRM",confirm,null));
        assertThrows(org.springframework.dao.DataAccessException.class,()->driver.run(UUID.randomUUID(),"CONFIRM",command(assignment,null,false),null));
        UUID courierKey=UUID.randomUUID();var courierResult=JSON.readTree(driver.run(courierKey,"CONFIRM",confirm,null)).get("result");
        assertTrue(courierResult.get("workspace").get("courierConfirmed").asBoolean());
        assertFalse(courierResult.get("workspace").get("opsConfirmed").asBoolean());
        assertTrue(courierResult.get("workspace").get("completed").isNull());
        assertFalse(courierResult.get("workspace").get("canConfirm").asBoolean());
        assertEquals(heldBefore,scalar(fixture,"SELECT md5(jsonb_agg(to_jsonb(t) ORDER BY parcel_id)::text) FROM dispatch.pilot_custody t"));
        assertEquals(movementBefore,Long.parseLong(scalar(fixture,"SELECT count(*) FROM dispatch.custody_movement")));
        String beforeFinal=mutableDigest(fixture);
        fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit ADD CONSTRAINT injected_release_audit_failure CHECK(operation<>'RELEASE_OPS_CONFIRM') NOT VALID");
        try {
            var auditFailure=assertThrows(org.springframework.dao.DataAccessException.class,()->ops.run(UUID.randomUUID(),"CONFIRM",confirm,null));
            assertTrue(auditFailure.getMostSpecificCause().getMessage().contains("injected_release_audit_failure"));
        }
        finally {fixture.database().ownerExecute("ALTER TABLE dispatch.station_command_audit DROP CONSTRAINT injected_release_audit_failure");}
        assertEquals(beforeFinal,mutableDigest(fixture));
        var rollback=assertThrows(IllegalStateException.class,()->ops.run(UUID.randomUUID(),"CONFIRM",confirm,()->{throw new IllegalStateException("OWNED_RELEASE_AFTER_WRITE_ROLLBACK");}));
        assertEquals("OWNED_RELEASE_AFTER_WRITE_ROLLBACK",rollback.getMessage());assertEquals(beforeFinal,mutableDigest(fixture));
        UUID winner=null;String written=null;
        try(var executor=Executors.newFixedThreadPool(2)) {
            var go=new CountDownLatch(1);var keys=List.of(UUID.randomUUID(),UUID.randomUUID());var outcomes=new ArrayList<Future<Object>>();
            for(UUID key:keys)outcomes.add(executor.submit(()->{assertTrue(go.await(5,TimeUnit.SECONDS));try{return ops.run(key,"CONFIRM",confirm,null);}catch(org.springframework.dao.DataAccessException failure){return failure;}}));
            go.countDown();int success=0,denied=0;
            for(int i=0;i<outcomes.size();i++) {Object outcome=outcomes.get(i).get(30,TimeUnit.SECONDS);if(outcome instanceof String response){success++;winner=keys.get(i);written=response;}else{assertInstanceOf(org.springframework.dao.DataAccessException.class,outcome);denied++;}}
            assertEquals(1,success);assertEquals(1,denied);
        }
        var result=JSON.readTree(Objects.requireNonNull(written)).get("result");
        assertTrue(result.get("workspace").get("opsConfirmed").asBoolean());assertFalse(result.get("workspace").get("canConfirm").asBoolean());
        String movement=result.get("workspace").get("completed").get("movementId").asString();assertEquals(movementBefore+1,Long.parseLong(scalar(fixture,"SELECT count(*) FROM dispatch.custody_movement")));
        assertEquals("2",scalar(fixture,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER' AND current_courier_id='"+courier+"' AND custody_version=6 AND current_movement_id='"+movement+"'"));
        assertEquals("2",scalar(fixture,"SELECT count(*) FROM dispatch.custody_movement_item WHERE movement_id='"+movement+"' AND previous_version=5 AND current_version=6"));
        assertEquals("1",scalar(fixture,"SELECT count(*) FROM dispatch.custody_movement WHERE id='"+movement+"' AND movement_kind='STATION_DELIVERY_RELEASE' AND trip_id IS NULL AND receiving_receipt_id IS NULL AND delivery_assignment_id='"+assignment+"'"));
        String completedDigest=mutableDigest(fixture);UUID replayKey=Objects.requireNonNull(winner);
        assertTrue(JSON.readTree(ops.run(replayKey,"CONFIRM",confirm,null)).get("result").get("receipt").get("replayed").asBoolean());
        var oldCourier=JSON.readTree(driver.run(courierKey,"CONFIRM",confirm,null)).get("result");
        assertTrue(oldCourier.get("receipt").get("replayed").asBoolean());assertTrue(oldCourier.get("workspace").get("completed").isNull());
        assertEquals(completedDigest,mutableDigest(fixture));assertEquals(unchanged,immutable(fixture));
        assertFalse(jdbc.queryForObject("SELECT has_table_privilege(current_user,'dispatch.delivery_release_scan','SELECT,INSERT,UPDATE,DELETE') OR has_table_privilege(current_user,'dispatch.delivery_release_confirmation','SELECT,INSERT,UPDATE,DELETE')",Boolean.class));
        assertFalse(jdbc.queryForObject("SELECT has_function_privilege(current_user,'dispatch.station_release_command(uuid,uuid,bigint,uuid,text,text,uuid,uuid,text,jsonb)','EXECUTE')",Boolean.class));
    }
}
