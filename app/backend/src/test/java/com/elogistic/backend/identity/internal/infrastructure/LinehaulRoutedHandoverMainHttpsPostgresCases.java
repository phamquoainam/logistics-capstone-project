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
        final HttpClient client;String access,csrf;
        Browser(CourierNativeHttpsPreparation prepared)throws Exception{client=HttpClient.newBuilder().sslContext(prepared.tls()).cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();}
        public String toString(){return "OpsBrowserProtocol[redacted]";}
    }
    private static void protect(String value)throws Exception{
        assertNotNull(value);if(value.length()>=24)Files.writeString(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt"),value+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
    }
    private static HttpResponse<String> request(HttpClient client,String origin,String method,String path,Object body,String access,String csrf,Long version,UUID key,boolean browser)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(browser)r.header("Origin",origin);if(access!=null)r.header("Authorization","Bearer "+access);if(csrf!=null)r.header("X-CSRF-Token",csrf);
        if(version!=null)r.header("If-Match","\"i"+version+"\"");if(key!=null)r.header("Idempotency-Key",key.toString());if(body!=null)r.header("Content-Type","application/json");
        var reply=client.send(r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",reply.headers().firstValue("Cache-Control").orElse(""));if(!browser)assertTrue(reply.headers().allValues("Set-Cookie").isEmpty());return reply;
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
        var result=request(browser.client,origin,method,path,body,browser.access,csrf?browser.csrf:null,version,key,true);for(var cookie:browser.cookies.getCookieStore().getCookies()){
            protect(cookie.getValue());
            // CookieManager parses Max-Age as RFC 2965 version 1. Real browsers
            // send RFC 6265 name=value, without quotes/$Version/$Path/$Domain.
            cookie.setVersion(0);
        }return result;
    }
    private static Browser loginOps(CourierNativeHttpsPreparation prepared,String email,String password)throws Exception{
        var b=new Browser(prepared);String origin=prepared.origin.toString();var challenge=ops(b,origin,"GET","/api/v1/ops-auth/csrf",null,null,null,false);status(200,challenge,"OPS_CSRF_CHALLENGE");b.csrf=JSON.readTree(challenge.body()).get("csrfToken").asString();protect(b.csrf);
        var login=ops(b,origin,"POST","/api/v1/ops-auth/login",Map.of("email",email,"password",password),null,null,true);status(200,login,"MAIN_HANDOVER_OPS_LOGIN");b.access=JSON.readTree(login.body()).get("accessToken").asString();protect(b.access);
        var rebound=ops(b,origin,"GET","/api/v1/ops-auth/csrf",null,null,null,false);status(200,rebound,"OPS_SESSION_BOUND_CSRF");b.csrf=JSON.readTree(rebound.body()).get("csrfToken").asString();protect(b.csrf);return b;
    }
    private static LinehaulHandover.RoutedWorkspace workspace(HttpResponse<String> response){return JSON.readValue(response.body(),LinehaulHandover.RoutedWorkspace.class);}
    private static String own(AdminOnboardingPostgresFixture fixture,String sql)throws Exception{return CourierNativeAuthOnlyFixture.read(fixture,sql);}
    private static Map<String,Object> proof(LinehaulEffectiveRoute effective){var value=new LinkedHashMap<String,Object>();value.put("routeVersion",effective.routeVersion());value.put("routeRevisionId",effective.routeRevisionId());return value;}
    static void verify(AdminOnboardingPostgresFixture fixture,CourierNativeHttpsPreparation prepared,String courierLogin,String opsLogin,String password,Instant originalUntil,LinehaulPlanning.RoutedTrip original,UUID originSite,UUID destination,LinehaulRoutedReadMainHttpsPostgresCases.Revoker revoke)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"));assertNotNull(prepared.jar);assertTrue(Instant.now().isBefore(originalUntil));assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();String origin=prepared.origin.toString();UUID trip=original.trip().id();
        try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000)){
            var p=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,origin,prepared.origin.getPort(),smtp.port());p.putAll(fixture.runtimeSettings());
            for(String flag:List.of("support.tickets.enabled","support.tickets.organization-enabled","business.team.enabled","business.workspace.enabled"))p.put(flag,false);
            for(String flag:List.of("identity.admin-dashboard.enabled","dispatch.network-write.enabled","identity.operations.enabled","identity.courier-native.enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-courier-labels-enabled","shipping.pilot.linehaul-handover-enabled"))p.put(flag,true);
            for(String key:List.of("identity.operations.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))p.put(key,"TEST");
            for(String flag:List.of("shipping.pilot.linehaul-transport-enabled","shipping.pilot.linehaul-incident-reports-enabled","shipping.pilot.linehaul-incident-handling-enabled","shipping.pilot.linehaul-reroute-enabled"))p.put(flag,false);
            p.put("PG_DB_URL",fixture.database().url());p.put("PG_RUNTIME_USER",fixture.database().runtime());p.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            try(var process=CourierCompletionFullBackendProcess.start(p,prepared.directory,prepared.tls(),origin);var client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
                prepared.ready(originalUntil);prepared.requireCurrent();assertTrue(process.isAlive());
                String driverPath="/api/v1/courier/trips/"+trip+"/handover",opsPath="/api/v1/ops/sites/"+originSite+"/transfers/"+trip+"/handover",view="?view=ROUTING_2";
                status(401,request(client,origin,"GET",driverPath+view,null,null,null,null,null,false),"NATIVE_ADMISSION_REQUIRED");var session=login(client,origin,courierLogin,password);var browser=loginOps(prepared,opsLogin,password);
                try{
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
                    for(var scan:scans){status(201,request(client,origin,"POST",driverPath+"/scans"+view,scan,session.access(),null,version,UUID.randomUUID(),false),"MAIN_NATIVE_EXACT_SCAN");status(201,ops(browser,origin,"POST",opsPath+"/scans"+view,scan,version,UUID.randomUUID(),true),"MAIN_OPS_EXACT_SCAN");}
                    var confirm=Map.of("routing",route);status(403,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),false),"OPS_MUTATION_REQUIRES_CSRF");status(409,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),true),"OPS_BEFORE_DRIVER_DENIED");assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    UUID driverKey=UUID.randomUUID();status(201,request(client,origin,"POST",driverPath+"/confirmations"+view,Map.of("routing",route,"vehicleChecked",true,"loadChecked",true),session.access(),null,version,driverKey,false),"MAIN_SYNTHETIC_CHECKLIST_DRIVER_CONFIRM");assertEquals("0",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    UUID key=UUID.randomUUID();var result=ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,key,true);status(201,result,"MAIN_OPS_FINAL_COMMIT");var committed=JSON.readValue(result.body(),LinehaulHandover.RoutedResult.class);assertFalse(committed.receipt().replayed());assertEquals("HANDOVER_CONFIRMED",committed.workspace().trip().state());assertEquals(version+1,committed.workspace().trip().version());assertEquals(before.effectiveRoute().routeRevisionId(),committed.workspace().effectiveRoute().routeRevisionId());assertEquals(original.trip().route(),committed.workspace().trip().route());assertEquals("\"i"+(version+1)+"\"",result.headers().firstValue("ETag").orElse(""));
                    assertEquals("1",own(fixture,"SELECT count(*)FROM dispatch.custody_movement WHERE trip_id='"+trip+"'::uuid AND movement_kind='OUTBOUND_HANDOVER'"));assertEquals("2",own(fixture,"SELECT count(*)FROM dispatch.pilot_custody c JOIN dispatch.custody_movement m ON m.id=c.current_movement_id WHERE m.trip_id='"+trip+"'::uuid AND c.current_holder_kind='COURIER'AND c.current_courier_id=m.driver_id AND c.custody_version=2"));
                    var replay=ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,key,true);status(200,replay,"MAIN_OWN_KEY_REPLAY_AFTER_CUSTODY_MOVED");var repeated=JSON.readValue(replay.body(),LinehaulHandover.RoutedResult.class);assertTrue(repeated.receipt().replayed());assertEquals(committed.workspace(),repeated.workspace());
                    var recovery=ops(browser,origin,"GET","/api/v1/ops/sites/"+originSite+"/handover-commands/"+key+view,null,null,null,false);status(200,recovery,"MAIN_OPS_OWN_KEY_RECOVERY");assertEquals(repeated,JSON.readValue(recovery.body(),LinehaulHandover.RoutedResult.class));
                    status(409,ops(browser,origin,"POST",opsPath+"/confirmations"+view,Map.of("routing",stale),version,key,true),"CHANGED_ORIGINAL_INTENT_CONFLICTS");status(412,ops(browser,origin,"POST",opsPath+"/confirmations"+view,confirm,version,UUID.randomUUID(),true),"FRESH_KEY_STALE_TRIP_DENIED");assertEquals("1",own(fixture,"SELECT count(*)FROM dispatch.custody_movement"));
                    var current=nativeRead(client,origin,driverPath+view,session);status(200,current,"MAIN_CURRENT_POST_HANDOVER_DETAIL");assertFalse(workspace(current).canHandover());assertEquals(committed.workspace().trip(),workspace(current).trip());
                    status(200,nativeRead(client,origin,"/api/v1/courier/linehaul-commands/"+driverKey+view,session),"MAIN_DRIVER_OWN_KEY_RECOVERY");
                    assertEquals("8",own(fixture,"SELECT count(*)FROM dispatch.station_command_receipt r JOIN dispatch.station_command_audit a ON a.id=r.audit_id WHERE r.target_id='"+trip+"'::uuid AND r.operation LIKE'HANDOVER_%'AND a.operation_key=r.operation_key"));
                    revoke.revoke();status(401,nativeRead(client,origin,driverPath+view,session),"REAL_IAM_REVOKE_INVALIDATES_OLD_NATIVE_TOKEN");var fresh=login(client,origin,courierLogin,password);
                    try{status(403,nativeRead(client,origin,driverPath+view,fresh),"FRESH_NATIVE_MISSING_ENDPOINT_DENIED");status(403,nativeRead(client,origin,"/api/v1/courier/handovers"+view+"&after="+trip+"&limit=1",fresh),"CURSOR_CANNOT_HIDE_ENDPOINT_DENIAL");}finally{status(204,request(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",fresh.refresh()),null,null,null,null,false),"NATIVE_LOGOUT");status(401,nativeRead(client,origin,"/api/v1/courier-auth/me",fresh),"LOGOUT_REVOKED");}
                    prepared.requireCurrent();assertTrue(process.isAlive());var facts=new TreeMap<String,Object>();facts.put("classification","REAL_MAIN_NATIVE_JWT_OPS_COOKIE_CSRF_HTTPS_ROUTED_HANDOVER_SCOPED_PASS");facts.put("sourceSha",prepared.metadata.get("sourceSha"));facts.put("jarSha256",prepared.metadata.get("jarSha256"));facts.put("helperSha256",prepared.metadata.get("helperSha256"));facts.put("leafSha256",prepared.metadata.get("certificateDerSha256"));facts.put("originalAuthorityUntil",originalUntil.toString());facts.put("exactTwoCourierHeldOneMovementAndEightReceiptAuditPairs",true);facts.put("ownReplayRecoveryNoSecondMovement",true);facts.put("originalRouteAndRecordedRouteProofPreserved",true);facts.put("actualRevoke401FreshLogin403",true);facts.put("transportAndRerouteApprovalFlagsOff",true);facts.put("syntheticChecklistNotRealVehicleInspection",true);facts.put("notInstalledNativeOrWebUiOrFullReroute",true);facts.put("sharedTargetActions",0);Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"routed-handover-main-consumer-safe.json"),JSON.writeValueAsString(facts),StandardOpenOption.CREATE_NEW);
                }finally{try{status(204,ops(browser,origin,"POST","/api/v1/ops-auth/logout",null,null,null,true),"OPS_LOGOUT");}finally{browser.cookies.getCookieStore().removeAll();browser.access=null;browser.csrf=null;browser.client.close();}}
            }finally{p.clear();}
        }
    }
    private LinehaulRoutedHandoverMainHttpsPostgresCases(){}
}
