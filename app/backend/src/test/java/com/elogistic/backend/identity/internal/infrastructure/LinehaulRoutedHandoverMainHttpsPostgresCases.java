package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Packaged Main only, same genuine records. Synthetic test checklist input is not
 * installed Native, Web UI or real-world vehicle inspection acceptance. */
final class LinehaulRoutedHandoverMainHttpsPostgresCases {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private record NativeSession(String access,String refresh){public String toString(){return "NativeSession[redacted]";}}
    private static final class Browser {
        final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        final HttpClient client;final String requestOrigin;String access,csrf;
        Browser(CourierNativeHttpsPreparation prepared,String requestOrigin)throws Exception{this.requestOrigin=requestOrigin;client=HttpClient.newBuilder().sslContext(prepared.tls()).cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();}
        public String toString(){return "OpsBrowserProtocol[redacted]";}
    }
    private static void protect(String value)throws Exception{
        assertNotNull(value);if(value.length()>=24)Files.writeString(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt"),value+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
    }
    private static HttpResponse<String> request(HttpClient client,String origin,String method,String path,Object body,String access,String csrf,Long version,UUID key,boolean browser)throws Exception{
        return request(client,origin,method,path,body,access,csrf,version,key,browser?origin:null);
    }
    private static HttpResponse<String> request(HttpClient client,String origin,String method,String path,Object body,
            String access,String csrf,Long version,UUID key,String requestOrigin)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(requestOrigin!=null)r.header("Origin",requestOrigin);if(access!=null)r.header("Authorization","Bearer "+access);if(csrf!=null)r.header("X-CSRF-Token",csrf);
        if(version!=null)r.header("If-Match","\"i"+version+"\"");if(key!=null)r.header("Idempotency-Key",key.toString());if(body!=null)r.header("Content-Type","application/json");
        var reply=client.send(r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",reply.headers().firstValue("Cache-Control").orElse(""));if(requestOrigin==null)assertTrue(reply.headers().allValues("Set-Cookie").isEmpty());return reply;
    }
    private static void status(int expected,HttpResponse<String> reply,String stage){
        String code="";try{var node=JSON.readTree(reply.body());if(node!=null&&node.get("code")!=null){String value=node.get("code").asString();if(value.matches("[A-Z_]{1,64}"))code=value;}}catch(RuntimeException ignored){}
        assertEquals(expected,reply.statusCode(),stage+" "+code);
    }
    private static NativeSession login(HttpClient client,String origin,String email,String password)throws Exception{
        var reply=request(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email",email,"password",password),null,null,null,null,false);status(200,reply,"MAIN_HANDOVER_NATIVE_LOGIN");var v=JSON.readTree(reply.body());var session=new NativeSession(v.get("accessToken").asString(),v.get("refreshToken").asString());protect(session.access());protect(session.refresh());return session;
    }
    private static HttpResponse<String> nativeRead(HttpClient client,String origin,String path,NativeSession session)throws Exception{return request(client,origin,"GET",path,null,session.access(),null,null,null,false);}
    private static HttpResponse<String> ops(Browser browser,String origin,String method,String path,Object body,Long version,UUID key,boolean csrf)throws Exception{
        var result=request(browser.client,origin,method,path,body,browser.access,csrf?browser.csrf:null,version,key,browser.requestOrigin);for(var cookie:browser.cookies.getCookieStore().getCookies()){
            protect(cookie.getValue());
            // CookieManager parses Max-Age as RFC 2965 version 1. Real browsers
            // send RFC 6265 name=value, without quotes/$Version/$Path/$Domain.
            cookie.setVersion(0);
        }return result;
    }
    private static Browser loginOps(CourierNativeHttpsPreparation prepared,String email,String password,String requestOrigin)throws Exception{
        var b=new Browser(prepared,requestOrigin);String origin=prepared.origin.toString();var challenge=ops(b,origin,"GET","/api/v1/ops-auth/csrf",null,null,null,false);status(200,challenge,"OPS_CSRF_CHALLENGE");b.csrf=JSON.readTree(challenge.body()).get("csrfToken").asString();protect(b.csrf);
        var login=ops(b,origin,"POST","/api/v1/ops-auth/login",Map.of("email",email,"password",password),null,null,true);status(200,login,"MAIN_HANDOVER_OPS_LOGIN");b.access=JSON.readTree(login.body()).get("accessToken").asString();protect(b.access);
        var rebound=ops(b,origin,"GET","/api/v1/ops-auth/csrf",null,null,null,false);status(200,rebound,"OPS_SESSION_BOUND_CSRF");b.csrf=JSON.readTree(rebound.body()).get("csrfToken").asString();protect(b.csrf);return b;
    }
    private static LinehaulHandover.RoutedWorkspace workspace(HttpResponse<String> response){return JSON.readValue(response.body(),LinehaulHandover.RoutedWorkspace.class);}
    private static String own(AdminOnboardingPostgresFixture fixture,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(fixture,sql);}
    private static Map<String,Object> proof(LinehaulEffectiveRoute effective){var value=new LinkedHashMap<String,Object>();value.put("routeVersion",effective.routeVersion());value.put("routeRevisionId",effective.routeRevisionId());return value;}
    static void verify(AdminOnboardingPostgresFixture fixture,CourierNativeHttpsPreparation prepared,String courierLogin,String opsLogin,String password,Instant originalUntil,LinehaulPlanning.RoutedTrip original,UUID originSite,UUID destination,LinehaulRoutedReadMainHttpsPostgresCases.Revoker revoke,boolean receiveAtHub)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"));assertNotNull(prepared.jar);assertTrue(Instant.now().isBefore(originalUntil));assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        var nativeConsumer=RoutedLinehaulNativeHost.configured();
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();String origin=prepared.origin.toString();UUID trip=original.trip().id();
        try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000);
            var frontend=receiveAtHub?new CourierNativeOpsWebHost(prepared,web,originalUntil,false,true):null){
            String opsOrigin=frontend==null?origin:frontend.origin().toString();
            var p=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,opsOrigin,prepared.origin.getPort(),smtp.port());p.putAll(fixture.runtimeSettings());
            for(String flag:List.of("support.tickets.enabled","support.tickets.organization-enabled","business.team.enabled","business.workspace.enabled"))p.put(flag,false);
            for(String flag:List.of("identity.admin-dashboard.enabled","dispatch.network-write.enabled","identity.operations.enabled","identity.courier-native.enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-courier-labels-enabled","shipping.pilot.linehaul-handover-enabled"))p.put(flag,true);
            for(String key:List.of("identity.operations.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))p.put(key,"TEST");
            for(String flag:List.of("shipping.pilot.linehaul-transport-enabled","shipping.pilot.linehaul-incident-reports-enabled","shipping.pilot.linehaul-incident-handling-enabled","shipping.pilot.linehaul-reroute-enabled"))p.put(flag,false);
            boolean transportMain=Boolean.getBoolean("test.reroute.transport-full-main");p.put("shipping.pilot.linehaul-transport-enabled",transportMain);p.put("shipping.pilot.linehaul-receiving-enabled",receiveAtHub);
            // The owned Host deliberately disables Flyway. Upgrade THIS genuine
            // populated cohort before Main, not only an independent schema probe.
            if(transportMain){LinehaulRoutedTransportPostgresCases.upgrade(fixture);assertEquals("83",fixture.database().flyway("83",fixture.realm()).info().current().getVersion().toString());}
            if(receiveAtHub){
                assertTrue(transportMain);
                LinehaulRoutedReceivingMainBrowserPostgresCases.upgrade(fixture);
            }
            p.put("PG_DB_URL",fixture.database().url());p.put("PG_RUNTIME_USER",fixture.database().runtime());p.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            try(var process=CourierCompletionFullBackendProcess.start(p,prepared.directory,prepared.tls(),origin);var client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
                prepared.ready(originalUntil);prepared.requireCurrent();assertTrue(process.isAlive());
                if(frontend!=null)frontend.start(process::isAlive);
                String driverPath="/api/v1/courier/trips/"+trip+"/handover",opsPath="/api/v1/ops/sites/"+originSite+"/transfers/"+trip+"/handover",view="?view=ROUTING_2";
                status(401,request(client,origin,"GET",driverPath+view,null,null,null,null,null,false),"NATIVE_ADMISSION_REQUIRED");var session=login(client,origin,courierLogin,password);var browser=loginOps(prepared,opsLogin,password,opsOrigin);
                try(var nativeHost=nativeConsumer==null?null:new RoutedLinehaulNativeHost(prepared,process::isAlive,originalUntil,courierLogin,password)){
                    var reply=nativeRead(client,origin,driverPath+view,session);status(200,reply,"MAIN_HANDOVER_NATIVE_DETAIL");var before=workspace(reply);long version=before.trip().version();
                    assertEquals("LINEHAUL_HANDOVER_ROUTING_2",before.schemaVersion());assertEquals(original.trip().version()+1,version);assertEquals("\"i"+version+"\"",reply.headers().firstValue("ETag").orElse(""));assertTrue(before.canHandover());assertEquals(destination,before.effectiveRoute().effectiveLeg().destinationSiteId());assertEquals(original.trip().route(),before.trip().route());assertEquals(original.trip().seal(),before.trip().seal());assertEquals(original.trip().assignment(),before.trip().assignment());
                    assertEquals(original.trip().items().size(),before.trip().items().size());for(int n=0;n<before.trip().items().size();n++){var item=before.trip().items().get(n);assertEquals(original.trip().items().get(n).parcelId(),item.parcelId());assertEquals(original.trip().items().get(n).shipmentId(),item.shipmentId());assertEquals("AP-P-"+item.parcelId().toString().replace("-",""),item.barcode());}
                    var read=ops(browser,origin,"GET",opsPath+view,null,null,null,false);status(200,read,"MAIN_HANDOVER_ORIGIN_DETAIL");assertEquals(before.trip(),workspace(read).trip());
                    status(200,nativeRead(client,origin,"/api/v1/courier/handovers"+view,session),"MAIN_HANDOVER_NATIVE_PAGE");
                    status(503,nativeRead(client,origin,driverPath,session),"LEGACY_CANNOT_REPRESENT_APPROVED_ROUTE");status(400,nativeRead(client,origin,driverPath+view+"&view=ROUTING_2",session),"DUPLICATE_SELECTOR_DENIED");status(404,nativeRead(client,origin,"/api/v1/courier/trips/"+UUID.randomUUID()+"/handover"+view,session),"UNKNOWN_TRIP_NOT_EMPTY");
                    status(401,nativeRead(client,origin,opsPath+view,session),"NATIVE_CANNOT_REUSE_OPS_PURPOSE");
                    var route=proof(before.effectiveRoute());var seal=Map.of("kind","SEAL","value",before.trip().seal().id().toString(),"routing",route);
                    var stale=new LinkedHashMap<String,Object>();stale.put("routeVersion",0);stale.put("routeRevisionId",null);
                    status(412,request(client,origin,"POST",driverPath+"/scans"+view,Map.of("kind","SEAL","value",before.trip().seal().id().toString(),"routing",stale),session.access(),null,version,UUID.randomUUID(),false),"STALE_ROUTE_PROOF_NO_WRITE");
                    var scans=new ArrayList<Map<String,Object>>();scans.add(seal);for(var item:before.trip().items())scans.add(Map.of("kind","PARCEL","value",item.barcode(),"routing",route));
                    // When the device is absent, use a separate command session to exercise the same receipt boundary.
                    var commandSession=nativeConsumer==null?login(client,origin,courierLogin,password):null;
                    for(var scan:scans){
                        if(commandSession!=null)status(201,request(client,origin,"POST",driverPath+"/scans"+view,scan,commandSession.access(),null,version,UUID.randomUUID(),false),"MAIN_NATIVE_EXACT_SCAN");
                        status(201,ops(browser,origin,"POST",opsPath+"/scans"+view,scan,version,UUID.randomUUID(),true),"MAIN_OPS_EXACT_SCAN");
                    }
                    var confirm=Map.of("routing",route);status(403,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),false),"OPS_MUTATION_REQUIRES_CSRF");status(409,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),true),"OPS_BEFORE_DRIVER_DENIED");assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    UUID driverKey;
                    if(commandSession!=null){
                        driverKey=UUID.randomUUID();
                        status(201,request(client,origin,"POST",driverPath+"/confirmations"+view,Map.of("routing",route,"vehicleChecked",true,"loadChecked",true),commandSession.access(),null,version,driverKey,false),"MAIN_SYNTHETIC_CHECKLIST_DRIVER_CONFIRM");
                    }else{
                        nativeHost.requireCurrent();
                        driverKey=Objects.requireNonNull(nativeConsumer.beforeHandover(nativeHost,before));
                        nativeHost.requireCurrent();
                    }
                    var driverReport=nativeRead(client,origin,driverPath+view,session);
                    status(200,driverReport,"MAIN_CURRENT_HANDOVER_PROOF");
                    var currentConfirmation=workspace(driverReport);
                    assertTrue(currentConfirmation.driverConfirmed());
                    assertEquals(before.trip(),currentConfirmation.trip());
                    assertEquals(before.effectiveRoute(),currentConfirmation.effectiveRoute());
                    assertFalse(currentConfirmation.scans().sealVerified());
                    assertTrue(currentConfirmation.scans().parcelIds().isEmpty());

                    // The current workspace isolates scans by session. The actor-owned receipt keeps the committed scan snapshot.
                    var recordedConfirmation=nativeRead(client,origin,"/api/v1/courier/linehaul-commands/"+driverKey+view,session);
                    status(200,recordedConfirmation,"MAIN_RECORDED_COURIER_CONFIRMATION");
                    var recorded=JSON.readValue(recordedConfirmation.body(),LinehaulHandover.RoutedResult.class);
                    var receipt=recorded.receipt();
                    assertTrue(receipt.replayed());
                    assertEquals(driverKey,receipt.operationId());
                    assertEquals(trip,receipt.targetId());
                    assertEquals("HANDOVER_COURIER_CONFIRM",receipt.operation());
                    assertEquals(version,receipt.committedVersion());
                    assertEquals("COMMITTED",receipt.outcome());
                    var confirmed=recorded.workspace();
                    assertTrue(confirmed.driverConfirmed());
                    assertEquals(before.trip(),confirmed.trip());
                    assertEquals(before.effectiveRoute(),confirmed.effectiveRoute());
                    assertTrue(confirmed.scans().sealVerified());
                    var expectedParcels=before.trip().items().stream().map(LinehaulPlanning.Item::parcelId).toList();
                    assertEquals(expectedParcels.size(),confirmed.scans().parcelIds().size());
                    assertEquals(new HashSet<>(expectedParcels),new HashSet<>(confirmed.scans().parcelIds()));
                    assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    UUID key=UUID.randomUUID();var result=ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,key,true);status(201,result,"MAIN_OPS_FINAL_COMMIT");var committed=JSON.readValue(result.body(),LinehaulHandover.RoutedResult.class);assertFalse(committed.receipt().replayed());assertEquals("HANDOVER_CONFIRMED",committed.workspace().trip().state());assertEquals(version+1,committed.workspace().trip().version());assertEquals(before.effectiveRoute().routeRevisionId(),committed.workspace().effectiveRoute().routeRevisionId());assertEquals(original.trip().route(),committed.workspace().trip().route());assertEquals("\"i"+(version+1)+"\"",result.headers().firstValue("ETag").orElse(""));
                    assertEquals("1",own(fixture,"SELECT count(*)FROM dispatch.custody_movement WHERE trip_id='"+trip+"'::uuid AND movement_kind='OUTBOUND_HANDOVER'"));assertEquals("2",own(fixture,"SELECT count(*)FROM dispatch.pilot_custody c JOIN dispatch.custody_movement m ON m.id=c.current_movement_id WHERE m.trip_id='"+trip+"'::uuid AND c.current_holder_kind='COURIER'AND c.current_courier_id=m.driver_id AND c.custody_version=2"));
                    var replay=ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,key,true);status(200,replay,"MAIN_OWN_KEY_REPLAY_AFTER_CUSTODY_MOVED");var repeated=JSON.readValue(replay.body(),LinehaulHandover.RoutedResult.class);assertTrue(repeated.receipt().replayed());assertEquals(committed.workspace(),repeated.workspace());
                    var recovery=ops(browser,origin,"GET","/api/v1/ops/sites/"+originSite+"/handover-commands/"+key+view,null,null,null,false);status(200,recovery,"MAIN_OPS_OWN_KEY_RECOVERY");assertEquals(repeated,JSON.readValue(recovery.body(),LinehaulHandover.RoutedResult.class));
                    status(409,ops(browser,origin,"POST",opsPath+"/confirmations"+view,Map.of("routing",stale),version,key,true),"CHANGED_ORIGINAL_INTENT_CONFLICTS");status(412,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),true),"FRESH_KEY_STALE_TRIP_DENIED");assertEquals("1",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    var current=nativeRead(client,origin,driverPath+view,session);status(200,current,"MAIN_CURRENT_POST_HANDOVER_DETAIL");assertFalse(workspace(current).canHandover());assertEquals(committed.workspace().trip(),workspace(current).trip());
                    var driverRecovery=nativeRead(client,origin,"/api/v1/courier/linehaul-commands/"+driverKey+view,session);
                    status(200,driverRecovery,"MAIN_DRIVER_OWN_KEY_RECOVERY");
                    assertEquals(recorded,JSON.readValue(driverRecovery.body(),LinehaulHandover.RoutedResult.class));
                    assertEquals("8",own(fixture,"SELECT count(*)FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation LIKE'HANDOVER_%'AND a.operation_key=r.operation_key"));
                    if(transportMain)verifyTransport(fixture,prepared,client,session,browser,original,destination,originalUntil,nativeHost,nativeConsumer);
                    if(frontend!=null){
                        if (nativeConsumer == null) verifyDriverCannotReceive(fixture, client, origin, session, destination, before, false);
                        LinehaulRoutedReceivingMainBrowserPostgresCases.verifyOnExistingHost(fixture,prepared,frontend,smtp,
                            opsLogin,password,originalUntil,trip,original.trip().route().destinationSiteId(),destination,
                            original.trip().assignment().driverId(),true);
                        if (nativeConsumer == null) verifyDriverCannotReceive(fixture, client, origin, session, destination, before, true);
                        assertTrue(process.isAlive());
                    }
                    if(commandSession!=null)status(204,request(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",commandSession.refresh()),null,null,null,null,false),"NATIVE_COMMAND_SESSION_LOGOUT");
                    revoke.revoke();status(401,nativeRead(client,origin,driverPath+view,session),"REAL_IAM_REVOKE_INVALIDATES_OLD_NATIVE_TOKEN");var fresh=login(client,origin,courierLogin,password);
                    try{status(403,nativeRead(client,origin,driverPath+view,fresh),"FRESH_NATIVE_MISSING_ENDPOINT_DENIED");if(transportMain){status(403,nativeRead(client,origin,"/api/v1/courier/trips/"+trip+"/transport"+view,fresh),"TRANSPORT_FRESH_CURRENT_ENDPOINT_DENIED");status(403,nativeRead(client,origin,"/api/v1/courier/trips?view=TRANSPORT_ROUTING_2&after="+trip+"&limit=1",fresh),"TRANSPORT_CURSOR_CANNOT_HIDE_ENDPOINT_DENIAL");}status(403,nativeRead(client,origin,"/api/v1/courier/handovers"+view+"&after="+trip+"&limit=1",fresh),"CURSOR_CANNOT_HIDE_ENDPOINT_DENIAL");}finally{status(204,request(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",fresh.refresh()),null,null,null,null,false),"NATIVE_LOGOUT");status(401,nativeRead(client,origin,"/api/v1/courier-auth/me",fresh),"LOGOUT_REVOKED");}
                    prepared.requireCurrent();assertTrue(process.isAlive());var facts=new TreeMap<String,Object>();facts.put("classification","REAL_MAIN_NATIVE_JWT_OPS_COOKIE_CSRF_HTTPS_ROUTED_HANDOVER_SCOPED_PASS");facts.put("sourceSha",prepared.metadata.get("sourceSha"));facts.put("jarSha256",prepared.metadata.get("jarSha256"));facts.put("helperSha256",prepared.metadata.get("helperSha256"));facts.put("leafSha256",prepared.metadata.get("certificateDerSha256"));facts.put("originalAuthorityUntil",originalUntil.toString());facts.put("exactTwoCourierHeldOneMovementAndEightReceiptAuditPairs",true);facts.put("ownReplayRecoveryNoSecondMovement",true);facts.put("originalRouteAndRecordedRouteProofPreserved",true);facts.put("currentScansSessionIsolatedAndConfirmationReceiptExact",true);facts.put("actualRevoke401FreshLogin403",true);facts.put("transportAndRerouteApprovalFlagsOff",!transportMain);facts.put("transportEnabledForExplicitBoundedTest",transportMain);facts.put("receivingAndRerouteApprovalFlagsOff",!receiveAtHub);facts.put("syntheticChecklistNotRealVehicleInspection",nativeConsumer==null);facts.put("notInstalledNativeOrWebUiOrFullReroute",nativeConsumer==null);facts.put("externalNativePhaseCallbacksVerified",nativeConsumer!=null);facts.put("webUiAndDownstreamReceivingNotCovered",!receiveAtHub);facts.put("sameHostHubReceiving",receiveAtHub);facts.put("activeDriverDeniedHubReadSealAndConfirmation",receiveAtHub && nativeConsumer==null);facts.put("sharedTargetActions",0);Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"routed-handover-main-consumer-safe.json"),JSON.writeValueAsString(facts),StandardOpenOption.CREATE_NEW);
                }finally{try{status(204,ops(browser,origin,"POST","/api/v1/ops-auth/logout",null,null,null,true),"OPS_LOGOUT");}finally{browser.cookies.getCookieStore().removeAll();browser.access=null;browser.csrf=null;browser.client.close();}}
            }finally{p.clear();}
        }
    }

    // OPS-08-N05. A valid assigned Driver session cannot take the role of the receiving Hub.
    // Use the actual seal at ARRIVED and only committed Hub scan IDs for the later replay.
    private static void verifyDriverCannotReceive(AdminOnboardingPostgresFixture fixture, HttpClient client,
            String origin, NativeSession session, UUID destination, LinehaulHandover.RoutedWorkspace outbound,
            boolean afterReceiving) throws Exception {
        var trip = outbound.trip();
        String path = "/api/v1/ops/sites/" + destination + "/transfers/" + trip.id() + "/receiving";
        String view = "?view=ROUTING_2";
        var me = nativeRead(client, origin, "/api/v1/courier-auth/me", session);
        status(200, me, "DRIVER_ACTIVE_AT_RECEIVER");
        assertEquals(trip.assignment().driverId().toString(), JSON.readTree(me.body()).get("accountId").asString());

        String whereTrip = " WHERE trip_id='" + trip.id() + "'::uuid";
        String custody = "SELECT md5(jsonb_agg(to_jsonb(c) ORDER BY c.parcel_id)::text) FROM dispatch.pilot_custody c";
        String before = own(fixture, custody);
        long arrivedVersion = Long.parseLong(own(fixture, "SELECT trip_version FROM dispatch.linehaul_transport_event"
                + whereTrip + " AND kind='ARRIVE'"));
        UUID key = UUID.randomUUID();
        Map<String, Object> body;
        String suffix;
        if (!afterReceiving) {
            status(401, nativeRead(client, origin, path + view, session), "DRIVER_CANNOT_OPEN_HUB_RECEIVING");
            body = Map.of("kind", "SEAL", "value", trip.seal().id(), "routing", proof(outbound.effectiveRoute()));
            suffix = "/scans";
        } else {
            String ids = own(fixture, "SELECT to_json(scan_ids)::text FROM dispatch.linehaul_receiving_receipt"
                    + whereTrip + " AND site_id='" + destination + "'::uuid");
            var scans = JSON.readValue(ids, UUID[].class);
            assertEquals(trip.items().size() + 1, Set.of(scans).size());
            body = Map.of("scanIds", scans, "routing", proof(outbound.effectiveRoute()));
            suffix = "/confirmations";
        }
        status(401, request(client, origin, "POST", path + suffix + view, body, session.access(), null,
                arrivedVersion, key, false), afterReceiving ? "DRIVER_CANNOT_CONFIRM_HUB_RECEIPT" : "DRIVER_CANNOT_SCAN_AT_HUB");
        status(200, nativeRead(client, origin, "/api/v1/courier-auth/me", session), "DRIVER_STILL_ACTIVE_AFTER_DENIAL");
        assertEquals(before, own(fixture, custody));
        assertEquals(afterReceiving ? "1" : "0", own(fixture, "SELECT count(*) FROM dispatch.linehaul_receiving_receipt" + whereTrip));
        assertEquals(afterReceiving ? "2" : "1", own(fixture, "SELECT count(*) FROM dispatch.custody_movement" + whereTrip));
        for (String table : List.of("linehaul_receiving_scan", "station_command_receipt", "station_command_audit")) {
            assertEquals("0", own(fixture, "SELECT count(*) FROM dispatch." + table + " WHERE operation_key='" + key + "'::uuid"));
        }
    }

    private static void verifyTransport(AdminOnboardingPostgresFixture fixture,CourierNativeHttpsPreparation prepared,HttpClient client,NativeSession session,Browser browser,LinehaulPlanning.RoutedTrip original,UUID destination,Instant originalUntil,
            RoutedLinehaulNativeHost nativeHost,RoutedLinehaulNativeHost.Consumer nativeConsumer)throws Exception{
        String origin=prepared.origin.toString(),view="?view=ROUTING_2";UUID trip=original.trip().id();String path="/api/v1/courier/trips/"+trip;
        var detail=nativeRead(client,origin,path+"/transport"+view,session);status(200,detail,"MAIN_TRANSPORT_CURRENT_POST_HANDOVER");var start=JSON.readValue(detail.body(),LinehaulTransport.RoutedWorkspace.class);
        assertEquals("LINEHAUL_TRANSPORT_ROUTING_2",start.schemaVersion());assertEquals("HANDOVER_CONFIRMED",start.trip().state());assertTrue(start.canDepart());assertFalse(start.canArrive());assertEquals(2,start.courierHeldParcelIds().size());assertNull(start.departure());assertNull(start.departureRoute());assertNull(start.arrival());assertNull(start.arrivalRoute());assertEquals(destination,start.effectiveRoute().effectiveLeg().destinationSiteId());assertEquals(original.trip().route(),start.trip().route());
        assertEquals("\"i"+start.trip().version()+"\"",detail.headers().firstValue("ETag").orElse(""));
        var pageReply=nativeRead(client,origin,"/api/v1/courier/trips?view=TRANSPORT_ROUTING_2&limit=1",session);status(200,pageReply,"MAIN_TRANSPORT_ROUTED_PAGE");var page=JSON.readValue(pageReply.body(),LinehaulPlanning.RoutedPage.class);assertEquals("LINEHAUL_TRANSPORT_PAGE_ROUTING_2",page.schemaVersion());assertEquals(1,page.total());assertEquals(1,page.items().size());assertEquals(start.effectiveRoute(),page.items().getFirst().effectiveRoute());
        var planning=nativeRead(client,origin,"/api/v1/courier/trips?view=ROUTING_2&limit=1",session);status(200,planning,"PLANNING_ASSIGNED_ONLY_IS_DISTINCT");assertEquals(0,JSON.readValue(planning.body(),LinehaulPlanning.RoutedPage.class).total());
        status(401,request(client,origin,"GET",path+"/transport"+view,null,null,null,null,null,false),"TRANSPORT_NATIVE_ADMISSION_REQUIRED");status(401,request(client,origin,"GET",path+"/transport"+view,null,browser.access,null,null,null,false),"OPS_TOKEN_CANNOT_AUTHOR_NATIVE_TRANSPORT");
        status(503,nativeRead(client,origin,path+"/transport",session),"LEGACY_TRANSPORT_FAILS_CLOSED");status(503,nativeRead(client,origin,"/api/v1/courier/trips?view=TRANSPORT_1&after="+trip,session),"LEGACY_TRANSPORT_PAGE_FAILS_BEFORE_CURSOR");status(400,nativeRead(client,origin,path+"/transport"+view+"&view=ROUTING_2",session),"TRANSPORT_DUPLICATE_SELECTOR_DENIED");status(404,nativeRead(client,origin,"/api/v1/courier/trips/"+UUID.randomUUID()+"/transport"+view,session),"TRANSPORT_UNKNOWN_NOT_EMPTY");
        String custody=own(fixture,"SELECT md5(jsonb_agg(to_jsonb(c)ORDER BY c.parcel_id)::text)FROM dispatch.pilot_custody c");
        var stale=new LinkedHashMap<String,Object>();stale.put("routeVersion",0);stale.put("routeRevisionId",null);var proof=Map.of("routing",proof(start.effectiveRoute()));long version=start.trip().version();UUID departureKey=UUID.randomUUID();
        status(412,request(client,origin,"POST",path+"/departures"+view,Map.of("routing",stale),session.access(),null,version,UUID.randomUUID(),false),"TRANSPORT_STALE_ROUTE_NO_EVENT");assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.linehaul_transport_event"));
        if(nativeConsumer!=null){
            var recorded=nativeHost.collectTransport(nativeConsumer,start,
                    operation->readCommittedTransportKey(fixture,start,operation));
            verifyRecordedTransport(client,origin,path,view,session,start,recorded);
            assertTransportFacts(fixture,custody,trip);
            System.out.println("ROUTED_NATIVE_CALLBACKS_OWNING_READBACK_PASS");
            return;
        }
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.DEPART).isEmpty(),
                "DEPART_KEY_MUST_NOT_EXIST_BEFORE_COMMIT");
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.ARRIVE).isEmpty(),
                "ARRIVE_KEY_MUST_NOT_EXIST_BEFORE_COMMIT");
        var departed=request(client,origin,"POST",path+"/departures"+view,proof,session.access(),null,version,departureKey,false);status(201,departed,"MAIN_NATIVE_DEPART_COMMIT");var departure=JSON.readValue(departed.body(),LinehaulTransport.RoutedResult.class);assertFalse(departure.receipt().replayed());assertEquals("IN_TRANSIT",departure.workspace().trip().state());assertEquals(version+1,departure.workspace().trip().version());assertTrue(departure.workspace().canArrive());assertEquals(departure.workspace().effectiveRoute(),departure.workspace().departureRoute());assertEquals("\"i"+(version+1)+"\"",departed.headers().firstValue("ETag").orElse(""));assertEquals(custody,own(fixture,"SELECT md5(jsonb_agg(to_jsonb(c)ORDER BY c.parcel_id)::text)FROM dispatch.pilot_custody c"));
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.DEPART)
                .filter(departureKey::equals).isPresent(),"COMMITTED_DEPART_KEY_RESOLVES_WITHOUT_JOURNAL");
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.ARRIVE).isEmpty(),
                "ARRIVE_KEY_MUST_NOT_EXIST_AFTER_DEPART_ONLY");
        var repeat=request(client,origin,"POST",path+"/departures"+view,proof,session.access(),null,version,departureKey,false);status(200,repeat,"MAIN_DEPART_ORIGINAL_KEY_REPLAY");assertTrue(JSON.readValue(repeat.body(),LinehaulTransport.RoutedResult.class).receipt().replayed());assertEquals(departure.workspace(),JSON.readValue(repeat.body(),LinehaulTransport.RoutedResult.class).workspace());
        status(409,request(client,origin,"POST",path+"/departures"+view,Map.of("routing",stale),session.access(),null,version,departureKey,false),"TRANSPORT_CHANGED_INTENT_CONFLICT");status(412,request(client,origin,"POST",path+"/departures"+view,proof,session.access(),null,version,UUID.randomUUID(),false),"TRANSPORT_NEW_KEY_STALE_TRIP");
        UUID arrivalKey=UUID.randomUUID();var arrivalProof=Map.of("routing",proof(departure.workspace().effectiveRoute()));var arrived=request(client,origin,"POST",path+"/arrivals"+view,arrivalProof,session.access(),null,version+1,arrivalKey,false);status(201,arrived,"MAIN_NATIVE_ARRIVE_COMMIT");var arrival=JSON.readValue(arrived.body(),LinehaulTransport.RoutedResult.class);assertEquals("ARRIVED",arrival.workspace().trip().state());assertEquals(version+2,arrival.workspace().trip().version());assertFalse(arrival.workspace().canDepart());assertFalse(arrival.workspace().canArrive());assertEquals(departure.workspace().departure(),arrival.workspace().departure());assertEquals(departure.workspace().departureRoute(),arrival.workspace().departureRoute());assertEquals(arrival.workspace().effectiveRoute(),arrival.workspace().arrivalRoute());assertEquals(start.trip().route(),arrival.workspace().trip().route());assertEquals(start.trip().items(),arrival.workspace().trip().items());assertEquals(start.trip().seal(),arrival.workspace().trip().seal());assertEquals(start.trip().assignment(),arrival.workspace().trip().assignment());assertEquals(start.courierHeldParcelIds(),arrival.workspace().courierHeldParcelIds());
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.DEPART)
                .filter(departureKey::equals).isPresent(),"ORIGINAL_DEPART_KEY_REMAINS_AFTER_ARRIVE");
        assertTrue(readCommittedTransportKey(fixture,start,LinehaulTransport.Operation.ARRIVE)
                .filter(arrivalKey::equals).isPresent(),"COMMITTED_ARRIVE_KEY_RESOLVES_WITHOUT_JOURNAL");
        var recovery=nativeRead(client,origin,"/api/v1/courier/transport-commands/"+departureKey+view,session);status(200,recovery,"MAIN_ORIGINAL_DEPART_RECOVERY_AFTER_ARRIVAL");var recovered=JSON.readValue(recovery.body(),LinehaulTransport.RoutedResult.class);assertTrue(recovered.receipt().replayed());assertEquals(departure.workspace(),recovered.workspace());assertEquals("IN_TRANSIT",recovered.workspace().trip().state());
        var current=nativeRead(client,origin,path+"/transport"+view,session);status(200,current,"MAIN_CURRENT_ARRIVAL_SEPARATE_FROM_RECEIPT");assertEquals(arrival.workspace(),JSON.readValue(current.body(),LinehaulTransport.RoutedWorkspace.class));
        var arrivalReplay=request(client,origin,"POST",path+"/arrivals"+view,arrivalProof,session.access(),null,version+1,arrivalKey,false);status(200,arrivalReplay,"MAIN_ARRIVE_ORIGINAL_KEY_REPLAY");assertEquals(arrival.workspace(),JSON.readValue(arrivalReplay.body(),LinehaulTransport.RoutedResult.class).workspace());
        verifyRecordedTransport(client,origin,path,view,session,start,new RoutedLinehaulNativeHost.TransportKeys(departureKey,arrivalKey));
        assertTransportFacts(fixture,custody,trip);
        prepared.requireCurrent();assertTrue(Instant.now().isBefore(originalUntil));var facts=new TreeMap<String,Object>();facts.put("classification","REAL_MAIN_NATIVE_JWT_HTTPS_ROUTED_TRANSPORT_SCOPED_PASS_NOT_INSTALLED_ANDROID");facts.put("cohortFlywayVersion",fixture.database().flyway("83",fixture.realm()).info().current().getVersion().toString());for(String key:List.of("sourceSha","jarSha256","helperSha256"))facts.put(key,prepared.metadata.get(key));facts.put("leafSha256",prepared.metadata.get("certificateDerSha256"));facts.put("originalAuthorityUntil",originalUntil.toString());facts.put("exactTwoEventsTwoReceiptAuditPairsOneHandoverTwoCourierHeldNoReceiving",true);facts.put("originalDepartureRecoverySeparateFromCurrentArrival",true);facts.put("readOnlyCommittedTransportKeysBeforeAndAfterArrival",true);facts.put("originalRouteSealAssignmentLabelsAndCustodyUnchanged",true);facts.put("stale412Unknown404Legacy503Duplicate400Purpose401",true);facts.put("originalReplayChangedIntent409StaleNewKey412",true);facts.put("receivingNotYetExecutedAtTransportCheckpoint",true);facts.put("notInstalledNativeWebUiOrFullReroute",true);facts.put("sharedTargetActions",0);Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"routed-transport-main-consumer-safe.json"),JSON.writeValueAsString(facts),StandardOpenOption.CREATE_NEW);
    }
    private static Optional<UUID> readCommittedTransportKey(AdminOnboardingPostgresFixture fixture,
            LinehaulTransport.RoutedWorkspace start,LinehaulTransport.Operation operation)throws java.sql.SQLException{
        var trip=start.trip();
        var assignment=trip.assignment();
        var route=start.effectiveRoute();
        long committedVersion=trip.version()+switch(operation){
            case DEPART -> 1;
            case ARRIVE -> 2;
        };
        try (var connection=fixture.database().migrationConnection()){
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try (var statement=connection.createStatement()){
                try (var mode=statement.executeQuery("SHOW transaction_read_only")){
                    if(!mode.next()||!"on".equals(mode.getString(1))){
                        throw new IllegalStateException("READ_ONLY_TRANSPORT_KEY_TRANSACTION_REQUIRED");
                    }
                }
                statement.execute("SET LOCAL ROLE "+fixture.database().owner());
                try (var query=connection.prepareStatement("""
                        SELECT r.operation_key
                        FROM dispatch.linehaul_transport_event e
                        JOIN dispatch.station_command_receipt r
                          ON r.actor_id=e.actor_id AND r.site_id=e.receipt_site_id AND r.operation_key=e.operation_key
                        JOIN dispatch.station_command_audit a ON a.id=r.audit_id
                        WHERE e.trip_id=? AND e.actor_id=? AND e.receipt_site_id=? AND e.destination_site_id=?
                          AND e.assignment_id=? AND e.assignment_version=? AND e.seal_id=? AND e.handover_id=?
                          AND e.reroute_revision_id IS NOT DISTINCT FROM CAST(? AS UUID)
                          AND e.kind=? AND e.trip_version=? AND e.environment='TEST' AND r.environment=e.environment
                          AND r.operation='TRANSPORT_' || e.kind AND r.target_id=e.trip_id AND r.result_version=e.trip_version
                          AND r.session_id=e.session_id AND r.request_id=e.request_id AND r.security_version=e.security_version
                          AND r.facts->>'eventId'=e.id::text
                          AND a.actor_id=r.actor_id AND a.site_id=r.site_id AND a.operation_key=r.operation_key
                          AND a.request_id=r.request_id AND a.session_id=r.session_id AND a.security_version=r.security_version
                          AND a.operation=r.operation AND a.target_id=r.target_id AND a.result_version=r.result_version
                          AND a.input_digest=r.input_digest
                        """)){
                    query.setQueryTimeout(5);
                    query.setObject(1,trip.id());
                    query.setObject(2,assignment.driverId());
                    query.setObject(3,trip.route().originSiteId());
                    query.setObject(4,route.effectiveLeg().destinationSiteId());
                    query.setObject(5,assignment.id());
                    query.setLong(6,assignment.version());
                    query.setObject(7,trip.seal().id());
                    query.setObject(8,start.handoverId());
                    query.setObject(9,route.routeRevisionId());
                    query.setString(10,operation.name());
                    query.setLong(11,committedVersion);
                    try (var keys=query.executeQuery()){
                        if(!keys.next())return Optional.empty();
                        var key=keys.getObject(1,UUID.class);
                        if(keys.next())throw new IllegalStateException("AMBIGUOUS_COMMITTED_TRANSPORT_RECEIPT");
                        return Optional.of(key);
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }

    private static void verifyRecordedTransport(HttpClient client,String origin,String path,String view,NativeSession session,
            LinehaulTransport.RoutedWorkspace before,RoutedLinehaulNativeHost.TransportKeys keys)throws Exception{
        var departReceipt=nativeRead(client,origin,"/api/v1/courier/transport-commands/"+keys.departure()+view,session);
        var arriveReceipt=nativeRead(client,origin,"/api/v1/courier/transport-commands/"+keys.arrival()+view,session);
        status(200,departReceipt,"DEVICE_ORIGINAL_DEPART_KEY");status(200,arriveReceipt,"DEVICE_ORIGINAL_ARRIVE_KEY");
        var depart=JSON.readValue(departReceipt.body(),LinehaulTransport.RoutedResult.class);
        var arrive=JSON.readValue(arriveReceipt.body(),LinehaulTransport.RoutedResult.class);
        assertTrue(depart.receipt().replayed());assertTrue(arrive.receipt().replayed());
        var d=depart.workspace();var a=arrive.workspace();
        assertEquals("IN_TRANSIT",d.trip().state());assertEquals("ARRIVED",a.trip().state());
        assertEquals(before.trip().version()+1,d.trip().version());assertEquals(before.trip().version()+2,a.trip().version());
        assertTrue(d.canArrive());assertFalse(a.canDepart());assertFalse(a.canArrive());
        assertNotNull(d.departure());assertNotNull(a.arrival());
        assertEquals(d.trip().version(),d.departure().tripVersion());
        assertEquals(a.trip().version(),a.arrival().tripVersion());
        // Recorded events identify the same route at their own committed Trip version.
        var departureRoute=routeAtTripVersion(before.effectiveRoute(),d.departure().tripVersion());
        var arrivalRoute=routeAtTripVersion(before.effectiveRoute(),a.arrival().tripVersion());
        assertEquals(departureRoute,d.departureRoute());assertEquals(departureRoute,d.effectiveRoute());
        assertEquals(d.departure(),a.departure());assertEquals(departureRoute,a.departureRoute());
        assertEquals(arrivalRoute,a.arrivalRoute());assertEquals(arrivalRoute,a.effectiveRoute());
        assertEquals(before.trip().route(),a.trip().route());assertEquals(before.trip().items(),a.trip().items());
        assertEquals(before.trip().seal(),a.trip().seal());assertEquals(before.trip().assignment(),a.trip().assignment());
        assertEquals(before.courierHeldParcelIds(),d.courierHeldParcelIds());assertEquals(before.courierHeldParcelIds(),a.courierHeldParcelIds());
        var current=nativeRead(client,origin,path+"/transport"+view,session);status(200,current,"DEVICE_CURRENT_TRANSPORT_READBACK");
        assertEquals(a,JSON.readValue(current.body(),LinehaulTransport.RoutedWorkspace.class));
    }

    private static LinehaulEffectiveRoute routeAtTripVersion(LinehaulEffectiveRoute route,long version){
        return new LinehaulEffectiveRoute(route.schemaVersion(),route.tripId(),version,route.assignmentId(),
            route.assignmentVersion(),route.manifestId(),route.manifestVersion(),route.sealId(),route.routeKind(),
            route.routeVersion(),route.routeRevisionId(),route.originalDestinationSiteId(),route.effectiveLeg(),
            route.continuationStatus(),route.continuations());
    }

    private static void assertTransportFacts(AdminOnboardingPostgresFixture fixture,String custody,UUID trip)throws Exception{
        assertEquals(custody,own(fixture,"SELECT md5(jsonb_agg(to_jsonb(c)ORDER BY c.parcel_id)::text)FROM dispatch.pilot_custody c"));
        assertEquals("1",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
        assertEquals("2",own(fixture,"SELECT count(*)FROM dispatch.linehaul_transport_event"));
        assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.linehaul_receiving_receipt"));
        assertEquals("2",own(fixture,"SELECT count(*)FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE')AND a.operation_key=r.operation_key"));
    }

    private LinehaulRoutedHandoverMainHttpsPostgresCases(){}
}
