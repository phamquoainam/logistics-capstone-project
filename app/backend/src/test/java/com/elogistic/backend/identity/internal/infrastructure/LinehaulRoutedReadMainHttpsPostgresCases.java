package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.dispatch.api.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit isolated full Main JAR consumer; same genuine reroute records/deadline.
 * No installed Android, physical action, new policy/grant or named target. */
final class LinehaulRoutedReadMainHttpsPostgresCases {
    @FunctionalInterface interface Revoker {void revoke()throws Exception;}
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private record Session(String access,String refresh){@Override public String toString(){return "RoutedReadTestSession[redacted]";}}
    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,Object body,String token)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(token!=null)request.header("Authorization","Bearer "+token);if(body!=null)request.header("Content-Type","application/json");
        var response=client.send(request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));assertTrue(response.headers().allValues("Set-Cookie").isEmpty());return response;
    }
    private static void protect(String value)throws Exception{
        assertNotNull(value);assertFalse(value.isBlank());Files.writeString(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt"),value+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
    }
    private static Session login(HttpClient client,String origin,String login,String password)throws Exception{
        var reply=call(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email",login,"password",password),null);assertEquals(200,reply.statusCode(),"ROUTED_READ_REAL_NATIVE_LOGIN");
        var value=JSON.readTree(reply.body());var session=new Session(value.get("accessToken").asString(),value.get("refreshToken").asString());protect(session.access());protect(session.refresh());return session;
    }
    private static void logout(HttpClient client,String origin,Session session)throws Exception{
        assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",session.refresh()),null).statusCode());
        assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,session.access()).statusCode());
    }
    static void verify(AdminOnboardingPostgresFixture fixture,CourierNativeHttpsPreparation prepared,String login,String password,
        Instant originalUntil,LinehaulPlanning.RoutedTrip original,UUID destination,Revoker revoke)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"));assertNotNull(prepared.jar);
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());assertTrue(Instant.now().isBefore(originalUntil));
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();String origin=prepared.origin.toString();
        try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000)){
            var properties=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,origin,prepared.origin.getPort(),smtp.port());
            properties.putAll(fixture.runtimeSettings());
            for(String flag:List.of("support.tickets.enabled","support.tickets.organization-enabled","business.team.enabled","business.workspace.enabled"))properties.put(flag,false);
            for(String flag:List.of("identity.admin-dashboard.enabled","dispatch.network-write.enabled","identity.operations.enabled","identity.courier-native.enabled","merchant.network-coverage-write.enabled","shipping.pilot.station-inventory-enabled","shipping.pilot.station-sorting-enabled","shipping.pilot.station-manifest-enabled","shipping.pilot.linehaul-planning-enabled","shipping.pilot.linehaul-courier-labels-enabled"))properties.put(flag,true);
            for(String key:List.of("identity.operations.environment","identity.admin-dashboard.environment","identity.courier-native.environment"))properties.put(key,"TEST");
            for(String flag:List.of("shipping.pilot.linehaul-handover-enabled","shipping.pilot.linehaul-transport-enabled","shipping.pilot.linehaul-incident-reports-enabled","shipping.pilot.linehaul-incident-handling-enabled","shipping.pilot.linehaul-reroute-enabled"))properties.put(flag,false);
            properties.put("PG_DB_URL",fixture.database().url());properties.put("PG_RUNTIME_USER",fixture.database().runtime());properties.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            try(var process=CourierCompletionFullBackendProcess.start(properties,prepared.directory,prepared.tls(),origin);
                var client=HttpClient.newBuilder().sslContext(prepared.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
                prepared.ready(originalUntil);prepared.requireCurrent();assertTrue(process.isAlive());
                UUID trip=original.trip().id();String detailPath="/api/v1/courier/trips/"+trip+"?view=ROUTING_2",listPath="/api/v1/courier/trips?view=ROUTING_2";
                assertEquals(401,call(client,origin,"GET",detailPath,null,null).statusCode());
                var session=login(client,origin,login,password);
                var response=call(client,origin,"GET",detailPath,null,session.access());assertEquals(200,response.statusCode(),"REAL_MAIN_ROUTED_DETAIL_REQUIRED");
                var actual=JSON.readValue(response.body(),LinehaulPlanning.RoutedTrip.class);assertEquals("LINEHAUL_TRIP_ROUTING_2",actual.schemaVersion());
                assertEquals(original.trip().version()+1,actual.trip().version());assertEquals("\"i"+actual.trip().version()+"\"",response.headers().firstValue("ETag").orElse(""));
                assertEquals(original.trip().route(),actual.trip().route());assertEquals(original.trip().seal(),actual.trip().seal());assertEquals(original.trip().assignment(),actual.trip().assignment());
                assertEquals(destination,actual.effectiveRoute().effectiveLeg().destinationSiteId());assertEquals(LinehaulEffectiveRoute.RouteKind.REROUTED,actual.effectiveRoute().routeKind());assertEquals(1,actual.effectiveRoute().routeVersion());
                assertEquals(original.trip().items().size(),actual.trip().items().size());
                for(int n=0;n<original.trip().items().size();n++){
                    var expected=original.trip().items().get(n);var item=actual.trip().items().get(n);assertEquals(expected.parcelId(),item.parcelId());assertEquals(expected.shipmentId(),item.shipmentId());assertEquals("AP-P-"+expected.parcelId().toString().replace("-",""),item.barcode());
                }
                response=call(client,origin,"GET",listPath,null,session.access());assertEquals(200,response.statusCode());var page=JSON.readValue(response.body(),LinehaulPlanning.RoutedPage.class);
                assertEquals("LINEHAUL_TRIP_PAGE_ROUTING_2",page.schemaVersion());assertEquals(1,page.total());assertEquals(1,page.items().size());assertEquals(actual.effectiveRoute(),page.items().getFirst().effectiveRoute());
                assertEquals(503,call(client,origin,"GET","/api/v1/courier/trips/"+trip,null,session.access()).statusCode());
                assertEquals(503,call(client,origin,"GET","/api/v1/courier/trips?view=TRANSPORT_1",null,session.access()).statusCode());
                assertEquals(404,call(client,origin,"GET","/api/v1/courier/trips/"+UUID.randomUUID()+"?view=ROUTING_2",null,session.access()).statusCode());
                assertEquals(400,call(client,origin,"GET",listPath+"&view=ROUTING_2",null,session.access()).statusCode());
                revoke.revoke();prepared.requireCurrent();
                assertEquals(401,call(client,origin,"GET",detailPath,null,session.access()).statusCode(),"REVOKED_NATIVE_TOKEN_MUST_NOT_RETAIN_ROUTE");
                var current=login(client,origin,login,password);try{
                    assertEquals(403,call(client,origin,"GET",detailPath,null,current.access()).statusCode());
                    assertEquals(403,call(client,origin,"GET",listPath+"&after="+trip+"&limit=1",null,current.access()).statusCode(),"CURSOR_CANNOT_HIDE_CURRENT_ENDPOINT_DENIAL");
                }finally{logout(client,origin,current);}
                prepared.requireCurrent();assertTrue(process.isAlive());
                var facts=new TreeMap<String,Object>();facts.put("classification","REAL_MAIN_JAR_NATIVE_HTTPS_ROUTING2_SCOPED_PASS_NOT_INSTALLED_NATIVE");facts.put("sourceSha",prepared.metadata.get("sourceSha"));facts.put("jarSha256",prepared.metadata.get("jarSha256"));facts.put("helperSha256",prepared.metadata.get("helperSha256"));facts.put("leafSha256",prepared.metadata.get("certificateDerSha256"));facts.put("originalAuthorityUntil",originalUntil.toString());facts.put("originalAndEffectiveRouteSeparated",true);facts.put("exactExpectedLabels",true);facts.put("revoke401FreshLogin403",true);facts.put("sharedTargetActions",0);
                Files.writeString(Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY"),"reroute-main-read-consumer-safe.json"),JSON.writeValueAsString(facts),StandardOpenOption.CREATE_NEW);
            }finally{properties.clear();}
        }
    }
    private LinehaulRoutedReadMainHttpsPostgresCases(){}
}
