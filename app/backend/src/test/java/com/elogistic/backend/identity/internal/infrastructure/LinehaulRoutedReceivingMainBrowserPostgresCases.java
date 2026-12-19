package com.elogistic.backend.identity.internal.infrastructure;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Owned actual Browser/Main/PG consumer. No shared target or installed-Native claim. */
final class LinehaulRoutedReceivingMainBrowserPostgresCases {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static String read(AdminOnboardingPostgresFixture f,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(f,sql);}
    static Map<String,Object> properties(AdminOnboardingPostgresFixture f,Path web,CourierNativeHttpsPreparation prepared,
            CourierNativeOpsWebHost frontend,CustomerSmtpTestInbox smtp)throws Exception{
        var db=f.database();var p=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,frontend.origin().toString(),prepared.origin.getPort(),smtp.port());p.putAll(f.runtimeSettings());
        p.put("identity.security.origin",frontend.origin().toString());p.put("customer.security.origin",frontend.origin().toString());
        for(String flag:List.of("support.tickets.enabled","support.tickets.organization-enabled","business.team.enabled","business.workspace.enabled","shipping.pilot.linehaul-incident-reports-enabled","shipping.pilot.linehaul-incident-handling-enabled","shipping.pilot.linehaul-reroute-enabled"))p.put(flag,false);
        for(String flag:List.of("identity.admin-dashboard.enabled","dispatch.network-write.enabled","identity.operations.enabled","identity.courier-native.enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-receiving-enabled","shipping.pilot.linehaul-handover-enabled","shipping.pilot.linehaul-transport-enabled"))p.put(flag,true);
        for(String key:List.of("identity.operations.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))p.put(key,"TEST");
        p.put("PG_DB_URL",db.url());p.put("PG_RUNTIME_USER",db.runtime());p.put("PG_RUNTIME_PASSWORD",db.runtimePassword());
        return p;
    }
    static void upgrade(AdminOnboardingPostgresFixture f)throws Exception{
        var db=f.database();assertEquals("83",db.flyway("84",f.realm()).info().current().getVersion().toString());
        LinehaulRoutedReceivingSchemaPostgresCases.upgrade(db,f.realm());
        LinehaulUnfinishedFinalSchemaPostgresCases.upgrade(db,f.realm());
        LinehaulRoutedPhysicalSchemaPostgresCases.upgrade(db,f.realm());
        assertEquals("86",db.flyway("86",f.realm()).info().current().getVersion().toString());
        assertEquals(0,db.flyway("86",f.realm()).migrate().migrationsExecuted);
    }

    static void verify(AdminOnboardingPostgresFixture f,String opsLogin,String password,Instant until,UUID trip,UUID originalReceiver,UUID receiver,UUID driver)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"));assertTrue(Instant.now().isBefore(until));
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        upgrade(f);
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();
        try(var prepared=CourierNativeHttpsPreparation.forRun();var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000);
            var frontend=new CourierNativeOpsWebHost(prepared,web,until,false,true)){
            assertNotNull(prepared.jar);String origin=prepared.origin.toString();
            var p=properties(f,web,prepared,frontend,smtp);
            try(var process=CourierCompletionFullBackendProcess.start(p,prepared.directory,prepared.tls(),origin)){
                prepared.ready(until);prepared.requireCurrent();frontend.start(process::isAlive);
                verifyOnExistingHost(f,prepared,frontend,smtp,opsLogin,password,until,trip,originalReceiver,receiver,driver,false);
                assertTrue(process.isAlive());
            }finally{p.clear();}
        }
    }

    static void verifyOnExistingHost(AdminOnboardingPostgresFixture f,CourierNativeHttpsPreparation prepared,
            CourierNativeOpsWebHost frontend,CustomerSmtpTestInbox smtp,String opsLogin,String password,Instant until,
            UUID trip,UUID originalReceiver,UUID receiver,UUID driver,boolean complete)throws Exception{
        prepared.requireCurrent();
        String receiverCode=read(f,"SELECT code FROM dispatch.carrier_site WHERE id='"+receiver+"'::uuid");
        String immutableTrip="SELECT md5((to_jsonb(t)-ARRAY['state','version','revision_id','updated_by','updated_at'])::text) FROM dispatch.linehaul_trip t WHERE id='"+trip+"'::uuid";
        String old=read(f,immutableTrip);
        assertEquals("ARRIVED",read(f,"SELECT state FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        assertEquals("2",read(f,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER'AND current_courier_id='"+driver+"'::uuid AND custody_version=2 AND current_site_code IS NULL"));
        S003CustomerBrowserRuntime.verifyExistingRoutedReceiving(prepared,frontend.origin(),smtp,opsLogin,password,
            originalReceiver,receiver,receiverCode,trip,complete);
        prepared.requireCurrent();
        assertEquals(old,read(f,immutableTrip));
        assertEquals(complete?"RECEIVED":"RECEIVING",read(f,"SELECT state FROM dispatch.linehaul_trip WHERE id='"+trip+"'::uuid"));
        String received=complete?"2":"1", missing=complete?"0":"1";
        assertEquals(received,read(f,"SELECT count(*) FROM dispatch.pilot_custody c JOIN dispatch.carrier_site s ON s.code=c.current_site_code WHERE c.current_holder_kind='SITE'AND s.id='"+receiver+"'::uuid AND c.current_courier_id IS NULL AND c.custody_version=3"));
        assertEquals(missing,read(f,"SELECT count(*) FROM dispatch.pilot_custody WHERE current_holder_kind='COURIER'AND current_courier_id='"+driver+"'::uuid AND custody_version=2 AND current_site_code IS NULL"));
        assertEquals("1",read(f,"SELECT count(*) FROM dispatch.linehaul_receiving_receipt r JOIN dispatch.linehaul_reroute_revision rr ON rr.id=r.reroute_revision_id AND rr.destination_site_id=r.site_id WHERE r.trip_id='"+trip+"'::uuid"));
        assertEquals(received,read(f,"SELECT count(*) FROM dispatch.linehaul_receiving_item WHERE trip_id='"+trip+"'::uuid"));
        assertEquals("2",read(f,"SELECT count(*) FROM dispatch.custody_movement WHERE trip_id='"+trip+"'::uuid"));
        assertEquals(missing,read(f,"SELECT count(*) FROM dispatch.linehaul_receiving_discrepancy WHERE trip_id='"+trip+"'::uuid AND kind='MISSING'AND state='OPEN'"));
        assertEquals(complete?"5":"6",read(f,"SELECT count(*) FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation LIKE'RECEIVING_%'AND a.operation_key=r.operation_key"));
        var proof=new TreeMap<String,Object>();
        proof.put("scope",complete?"ACTUAL_BROWSER_MAIN_PG_ROUTED_COMPLETE_HUB_RECEIVING":"ACTUAL_BROWSER_MAIN_PG_ROUTED_PARTIAL_RECEIVING_NOT_INSTALLED_NATIVE");
        proof.put("sourceSha",prepared.metadata.get("sourceSha"));
        proof.put("jarSha256",prepared.metadata.get("jarSha256"));
        proof.put("helperSha256",prepared.metadata.get("helperSha256"));
        proof.put("originalAuthorityUntil",until.toString());
        proof.put("originalTripImmutable",true);
        proof.put("sharedTargetActions",0);
        if(complete){
            proof.put("bothParcelsAtAlternateHubOneReceiptOneMovementNoMissingFiveCommandAuditPairs",true);
        }else{
            proof.put("oneCurrentReceiverHeldOneOriginalCourierHeld",true);
            String tripKey = "'" + trip + "'::uuid";
            assertEquals("4", read(f, "SELECT count(*) FROM dispatch.linehaul_receiving_scan WHERE trip_id=" + tripKey));
            assertEquals("EXTRA,MATCHED,MATCHED,SEAL_MISMATCH", read(f,
                "SELECT string_agg(classification,',' ORDER BY classification) FROM dispatch.linehaul_receiving_scan WHERE trip_id=" + tripKey));
            assertEquals("EXTRA,MISSING,SEAL_MISMATCH", read(f,
                "SELECT string_agg(kind,',' ORDER BY kind) FROM dispatch.linehaul_receiving_discrepancy WHERE state='OPEN' AND trip_id=" + tripKey));
            assertEquals("PARCEL,SEAL", read(f,
                "SELECT string_agg(s.kind,',' ORDER BY s.kind) FROM dispatch.linehaul_receiving_receipt r " +
                "JOIN dispatch.linehaul_receiving_scan s ON s.trip_id=r.trip_id AND s.id=ANY(r.scan_ids) " +
                "WHERE cardinality(r.scan_ids)=2 AND s.classification='MATCHED' AND r.trip_id=" + tripKey));
            assertEquals("1", read(f,
                "SELECT count(*) FROM dispatch.linehaul_receiving_item i " +
                "JOIN dispatch.linehaul_receiving_scan s ON s.id=i.scan_id AND s.trip_id=i.trip_id AND s.parcel_id=i.parcel_id " +
                "WHERE s.classification='MATCHED' AND s.kind='PARCEL' AND i.trip_id=" + tripKey));
            proof.put("oneReceiptItemOneMovementOneOpenMissingSixCommandAuditPairs",true);
            proof.put("sealMismatchAndExtraRemainOpenOnlyMatchedScansInReceipt",true);
        }
        Files.writeString(prepared.directory.resolve("routed-receiving-main-browser-safe.json"),JSON.writeValueAsString(proof),StandardOpenOption.CREATE_NEW);
        System.out.println(complete?"GENUINE_ROUTED_COMPLETE_HUB_RECEIVING_BROWSER_MAIN_PG_PASS":"GENUINE_ROUTED_RECEIVING_BROWSER_MAIN_PG_PASS");
    }
    private LinehaulRoutedReceivingMainBrowserPostgresCases(){}
}
