package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.LinehaulIncidentReports;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Full packaged Backend only, original genuine Planning cohort and finite IAM deadline.
 * Default HTTP verification is Source/Test, not an installed Native attestation. */
public final class LinehaulIncidentNativeHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private LinehaulIncidentNativeHttpsRuntime(){}
    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,Object body,String token,Long version,UUID key)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(token!=null)r.header("Authorization","Bearer "+token);
        if(version!=null)r.header("If-Match","\"i"+version+"\"");if(key!=null)r.header("Idempotency-Key",key.toString());
        if(body!=null)r.header("Content-Type","application/json");
        var response=client.send(r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));assertTrue(response.headers().allValues("Set-Cookie").isEmpty());return response;
    }
    private static void protect(String value)throws Exception{
        assertNotNull(value);Files.writeString(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt"),value+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
    }
    private record Session(String access,String refresh){}
    private static Session login(HttpClient client,String origin,String login,String password)throws Exception{
        var reply=call(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email",login,"password",password),null,null,null);assertEquals(200,reply.statusCode(),"TRIP_HOST_REAL_NATIVE_LOGIN");
        var j=JSON.readTree(reply.body());var s=new Session(j.get("accessToken").asString(),j.get("refreshToken").asString());protect(s.access());protect(s.refresh());return s;
    }
    private static void logout(HttpClient client,String origin,Session s)throws Exception{
        assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",s.refresh()),null,null,null).statusCode());
        assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,s.access(),null,null).statusCode());
    }
    static void withHost(AdminOnboardingPostgresFixture fixture,UUID trip,UUID driver,String login,String password,Instant originalUntil,
        CourierNativeHttpsPreparation prepared,LinehaulIncidentNativeHttpsHost.Consumer consumer,UUID opsActor,UUID opsSite,String opsLogin,String opsSiteCode,CourierNativeIdentityControl identity)throws Exception{
        withHost(fixture,trip,driver,login,password,originalUntil,prepared,consumer,opsActor,opsSite,opsLogin,opsSiteCode,identity,false);
    }
    static void withHost(AdminOnboardingPostgresFixture fixture,UUID trip,UUID driver,String login,String password,Instant originalUntil,
        CourierNativeHttpsPreparation prepared,LinehaulIncidentNativeHttpsHost.Consumer consumer,UUID opsActor,UUID opsSite,String opsLogin,String opsSiteCode,CourierNativeIdentityControl identity,boolean handling)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"),"TRIP_HOST_REQUIRES_FULL_MAIN_JAR");assertNotNull(prepared.jar);
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());assertTrue(Instant.now().isBefore(originalUntil));
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();String origin=prepared.origin.toString();
        try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000);var frontend=new CourierNativeOpsWebHost(prepared,web,originalUntil,handling)){
            var p=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,frontend.origin().toString(),prepared.origin.getPort(),smtp.port());
            p.putAll(fixture.runtimeSettings());
            p.put("identity.security.origin",frontend.origin().toString());p.put("customer.security.origin",frontend.origin().toString());
            for(String flag:List.of("support.tickets.enabled","support.tickets.organization-enabled","business.team.enabled","business.workspace.enabled"))p.put(flag,false);
            // Full application retains the accepted M0 Network composition gates; no new authority.
            for(String flag:List.of("identity.admin-dashboard.enabled","dispatch.network-write.enabled","identity.operations.enabled","identity.courier-native.enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-incident-reports-enabled"))p.put(flag,true);
            for(String key:List.of("identity.operations.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))p.put(key,"TEST");
            p.put("shipping.pilot.linehaul-incident-handling-enabled",handling);
            p.put("shipping.pilot.linehaul-handover-enabled",false);p.put("shipping.pilot.linehaul-transport-enabled",false);
            p.put("PG_DB_URL",fixture.database().url());p.put("PG_RUNTIME_USER",fixture.database().runtime());p.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            try(var process=CourierCompletionFullBackendProcess.start(p,prepared.directory,prepared.tls(),origin);
                var client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
                String path="/api/v1/courier/incident-trip-contexts?view=INCIDENT_CONTEXT_1&limit=50";
                assertEquals(401,call(client,origin,"GET",path,null,null,null,null).statusCode());
                var session=login(client,origin,login,password);LinehaulIncidentReports.TripContext context;
                try{
                    var reply=call(client,origin,"GET",path,null,session.access(),null,null);assertEquals(200,reply.statusCode(),"TRIP_HOST_NORMAL_REPORT_ONLY_CONTEXT");
                    var page=JSON.readValue(reply.body(),LinehaulIncidentReports.ContextPage.class);assertEquals("AVAILABLE",page.availability());
                    context=page.items().stream().filter(t->t.tripId().equals(trip)).findFirst().orElseThrow();assertEquals(driver,context.driverId());assertTrue(context.tripVersion()>0);
                    assertEquals(503,call(client,origin,"GET","/api/v1/courier/trips?view=TRANSPORT_1",null,session.access(),null,null).statusCode(),"TRANSPORT_FLAG_MUST_STAY_OFF");
                }finally{logout(client,origin,session);}
                try(var issued=new LinehaulIncidentNativeHttpsHost(prepared,context,login,password,process::isAlive,originalUntil,identity,handling)){
                    frontend.start(process::isAlive);
                    try{
                    consumer.accept(issued);issued.requireCurrent();
                    var reportIds=new ArrayList<UUID>();
                    try(var connection=fixture.database().migrationConnection()){
                        try(var role=connection.createStatement()){role.execute("SET ROLE "+fixture.database().owner());}
                        try(var statement=connection.prepareStatement("SELECT id FROM dispatch.linehaul_incident_report WHERE trip_id=? AND actor_id=? ORDER BY report_sequence")){
                            statement.setObject(1,trip);statement.setObject(2,driver);
                            try(var rows=statement.executeQuery()){while(rows.next())reportIds.add(rows.getObject(1,UUID.class));}
                        }
                    }
                    assertFalse(reportIds.isEmpty(),"Same-record Ops acceptance requires the actual Native-created report");
                    assertTrue(reportIds.size()<=25,"Bounded SDK inbox verification must cover every produced report on its actual first page");
                    if(handling){
                        String destinationCode=CourierNativeAuthOnlyFixture.read(fixture,"SELECT code FROM dispatch.carrier_site WHERE id='"+context.destinationSiteId()+"'::uuid");
                        var originalReports=LinehaulIncidentHandlingNativeHttpsRuntime.currentReports(issued,reportIds);
                        S003CustomerBrowserRuntime.verifyExistingLinehaulIncidentHandling(prepared,frontend.origin(),smtp,opsActor,opsLogin,password,opsSite,opsSiteCode,context.destinationSiteId(),destinationCode,trip,reportIds);
                        LinehaulIncidentHandlingNativeHttpsRuntime.verifyFinalHttp(issued,originalReports);
                        consumer.afterHandling(issued);issued.requireCurrent();
                    }else S003CustomerBrowserRuntime.verifyExistingLinehaulIncidentInbox(prepared,frontend.origin(),smtp,opsActor,opsLogin,password,opsSite,opsSiteCode,trip,reportIds);
                    issued.requireCurrent();
                    }finally{frontend.close();}
                }
            }finally{p.clear();}
        }
    }
    private static void verifyHttp(LinehaulIncidentNativeHttpsHost host)throws Exception{
        host.requireCurrent();String origin=host.origin().toString();var credentials=host.credentials();var t=host.context();
        try(var client=HttpClient.newBuilder().sslContext(host.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
            var session=login(client,origin,credentials.login(),credentials.password());
            try{
                String path="/api/v1/courier/trips/"+t.tripId()+"/incidents";UUID key=UUID.randomUUID();
                var body=Map.of("assignmentId",t.assignmentId(),"assignmentVersion",t.assignmentVersion(),"type","INCIDENT","reason","Synthetic Source/Test Driver declaration; no physical incident attestation");
                var written=call(client,origin,"POST",path,body,session.access(),t.tripVersion(),key);assertEquals(201,written.statusCode(),"REAL_MAIN_JAR_REPORT_CREATED");
                var result=JSON.readValue(written.body(),LinehaulIncidentReports.Result.class);assertEquals(t.tripId(),result.report().tripId());assertEquals(t.tripVersion(),result.report().tripVersionAtReport());assertFalse(result.receipt().replayed());
                var recovered=call(client,origin,"GET","/api/v1/courier/incident-commands/"+key,null,session.access(),null,null);assertEquals(200,recovered.statusCode());
                var original=JSON.readValue(recovered.body(),LinehaulIncidentReports.Result.class);assertEquals(result.report(),original.report());assertEquals(result.receipt().operationId(),original.receipt().operationId());assertTrue(original.receipt().replayed());
                var history=call(client,origin,"GET",path,null,session.access(),null,null);assertEquals(200,history.statusCode());assertEquals(1,JSON.readValue(history.body(),LinehaulIncidentReports.History.class).total());
            }finally{logout(client,origin,session);}
        }
    }
    /** prepare APK/certificate/JAR first; this starts only an owned disposable Source/Test cohort. */
    public static void main(String[] args)throws Exception{
        if(args.length!=1||!Boolean.getBoolean("test.pod.full-application"))throw new IllegalArgumentException("Full packaged JAR and verify or owning Consumer class required");
        boolean verification="verify".equals(args[0]);
        if(!verification&&System.getProperty("test.pod.native-host-prepared","").isBlank())throw new IllegalArgumentException("External Native requires PREPARED artifact binding before cohort creation");
        LinehaulIncidentNativeHttpsHost.Consumer consumer;
        if(verification)consumer=LinehaulIncidentNativeHttpsRuntime::verifyHttp;
        else{
            if(!args[0].startsWith("com.elogistic.backend.identity.internal.infrastructure."))throw new IllegalArgumentException("Owning test Consumer required");
            consumer=(LinehaulIncidentNativeHttpsHost.Consumer)Class.forName(args[0]).getDeclaredConstructor().newInstance();
        }
        try(var prepared=CourierNativeHttpsPreparation.forRun()){
            IdentityGrantApplicationTests.withLinehaulIncidentNativeHost((f,trip,driver,login,password,until,opsActor,opsSite,opsLogin,opsSiteCode,identity)->withHost(f,trip,driver,login,password,until,prepared,consumer,opsActor,opsSite,opsLogin,opsSiteCode,identity));
        }
        System.out.println(verification?"LINEHAUL_FULL_MAIN_JAR_HTTPS_PG_SOURCE_TEST_PASS_NOT_INSTALLED_NATIVE":"LINEHAUL_NATIVE_CONSUMER_RETURNED_OWNING_PG_VERIFIED");
    }
}
