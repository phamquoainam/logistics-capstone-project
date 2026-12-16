package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.ProductionCourierConfiguration;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Standalone genuine M0 only. Full packaged Main JAR, isolated PG, existing Identity/Customer providers. */
public final class CourierNativeAuthOnlyHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private CourierNativeAuthOnlyHttpsRuntime(){}
    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,Object body,String token)throws Exception{
        var r=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(token!=null)r.header("Authorization","Bearer "+token);if(body!=null)r.header("Content-Type","application/json");
        var response=client.send(r.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));assertTrue(response.headers().allValues("Set-Cookie").isEmpty());return response;
    }
    private static void protect(String secret)throws Exception{
        assertNotNull(secret);Files.writeString(Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY")),"native-http-secrets.txt"),secret+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND,LinkOption.NOFOLLOW_LINKS);
    }
    private record Session(String access,String refresh){@Override public String toString(){return "AuthOnlySession[redacted]";}}
    private static Session login(HttpClient client,String origin,String email,String password)throws Exception{
        var result=call(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email",email,"password",password),null);assertEquals(200,result.statusCode(),"AUTH_ONLY_GENUINE_NATIVE_LOGIN");
        var j=JSON.readTree(result.body());var s=new Session(j.get("accessToken").asString(),j.get("refreshToken").asString());protect(s.access());protect(s.refresh());return s;
    }
    static boolean browserInviteRequested() {
        return switch (System.getProperty("test.courier.auth-only-browser-invite", "false")) {
            case "false" -> false;
            case "true" -> {
                if (!Boolean.getBoolean("test.pod.full-application") ||
                        !Files.isRegularFile(Path.of("../frontend/web/dist-customer/index.html"))) {
                    throw new IllegalStateException("AUTH_ONLY_BROWSER_BUILD_REQUIRED");
                }
                yield true;
            }
            default -> throw new IllegalArgumentException("INVALID_COURIER_BROWSER_INVITE_OPTION");
        };
    }
    static boolean expiryRequested() {
        return switch (System.getProperty("test.courier.auth-only-expiry", "false")) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("INVALID_COURIER_EXPIRY_OPTION");
        };
    }
    static void withHost(AdminOnboardingPostgresFixture fixture,String login,String password,Instant originalUntil,CourierNativeIdentityControl identity,
        CourierNativeHttpsPreparation prepared,CourierNativeAuthOnlyHttpsHost.Consumer consumer)throws Exception{
        assertTrue(Boolean.getBoolean("test.pod.full-application"),"AUTH_ONLY_REQUIRES_FULL_MAIN_JAR");assertNotNull(prepared.jar);
        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());assertTrue(Instant.now().isBefore(originalUntil));
        Path web=Path.of("../../app/frontend/web").toAbsolutePath().normalize();String origin=prepared.origin.toString();
        try(var smtp=new CustomerSmtpTestInbox(0,false,false,250,null,120000)){
            var p=S003CustomerBrowserRuntime.properties(web,prepared.directory,prepared.password,origin,prepared.origin.getPort(),smtp.port());p.putAll(fixture.runtimeSettings());
            for (String flag : ProductionCourierConfiguration.AUTH_ONLY_DISABLED_FEATURES) p.put(flag, false);
            p.put("logging.level." + CourierNativeAuthOnlyHttpsHost.REFRESH_LOG, "TRACE");
            p.put("logging.pattern.console", CourierNativeAuthOnlyHttpsHost.CONSOLE_PATTERN);
            p.put("spring.output.ansi.enabled", "never");
            if (expiryRequested()) p.put("spring.profiles.include", "courier-auth-only-expiry");
            p.put("identity.courier-native.enabled",true);p.put("identity.courier-native.environment","TEST");
            p.put("PG_DB_URL",fixture.database().url());p.put("PG_RUNTIME_USER",fixture.database().runtime());p.put("PG_RUNTIME_PASSWORD",fixture.database().runtimePassword());
            try(var process=CourierCompletionFullBackendProcess.start(p,prepared.directory,prepared.tls(),origin);
                var issued=new CourierNativeAuthOnlyHttpsHost(prepared,login,password,process::isAlive,originalUntil,identity)){
                CourierNativeAuthOnlyFixture.emptyBusiness(fixture);
                assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(0,0,0),issued.refreshCounts());
                if (expiryRequested()) assertTrue(Instant.now().plusSeconds(120).isBefore(originalUntil),
                        "INSUFFICIENT_ORIGINAL_WINDOW_FOR_EXPIRY");
                consumer.accept(issued);issued.requireCurrent();CourierNativeAuthOnlyFixture.emptyBusiness(fixture);
            }finally{p.clear();}
        }
    }
    private static void verifyHttp(CourierNativeAuthOnlyHttpsHost host)throws Exception{
        host.requireCurrent();String origin=host.origin().toString();var credentials=host.credentials();var before=host.identitySnapshot();var customer=host.customerControl();
        assertNotEquals(before.accountId(),customer.accountId());assertTrue(before.sessions().isEmpty());assertEquals(6,before.grants().size());
        try(var client=HttpClient.newBuilder().sslContext(host.tls()).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
            assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,null).statusCode());
            assertEquals(401,call(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email",customer.credentials().login(),"password",customer.credentials().password()),null).statusCode(),"ACTUAL_CUSTOMER_CANNOT_GAIN_COURIER_ADMISSION");
            assertEquals(before.grants(),host.identitySnapshot().grants());
            var first=login(client,origin,credentials.login(),credentials.password());
            var profile=call(client,origin,"GET","/api/v1/courier-auth/me",null,first.access());assertEquals(200,profile.statusCode());
            var subject=JSON.readTree(profile.body());assertEquals(Set.of("accountId","displayName","securityVersion"),subject.propertyNames());
            assertEquals(before.accountId().toString(),subject.get("accountId").asString());assertEquals(before.securityVersion(),subject.get("securityVersion").asLong());

            var admitted=host.identitySnapshot();assertEquals(before.grants(),admitted.grants());assertEquals(before.securityVersion(),admitted.securityVersion());assertEquals(1,admitted.sessions().stream().filter(s->s.revokedAt()==null).count());
            if (expiryRequested()) {
                var issued = admitted.sessions().getFirst();
                Instant deadline = issued.createdAt().plusSeconds(120);
                assertEquals(deadline,issued.absoluteExpiresAt());
                assertEquals(deadline,issued.idleExpiresAt());
                assertEquals(1,admitted.refreshes().size());
                assertEquals(issued.id(),admitted.refreshes().getFirst().sessionId());
                assertEquals(deadline,admitted.refreshes().getFirst().expiresAt());
                assertTrue(admitted.observedAt().isBefore(deadline));
                assertTrue(admitted.grants().stream().allMatch(g -> g.effectiveTo().isAfter(deadline.plusSeconds(1))),
                        "EXPIRY_MUST_PRECEDE_ORIGINAL_GRANT_END");
                Thread.sleep(Duration.between(admitted.observedAt(),deadline).plusMillis(100));
                host.requireCurrent();
                var expired = host.identitySnapshot();
                assertFalse(expired.observedAt().isBefore(deadline));
                assertEquals(admitted.sessions(),expired.sessions());
                assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(0,0,0),host.refreshCounts());
                assertEquals(401,call(client,origin,"POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",first.refresh()),null).statusCode());
                var denied = host.identitySnapshot();
                assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(1,1,1),host.refreshCounts());
                assertEquals(admitted.securityVersion(),denied.securityVersion());
                assertEquals(admitted.grants(),denied.grants());
                assertEquals(admitted.sessions(),denied.sessions());
                assertEquals(admitted.refreshes(),denied.refreshes());
                return;
            }
            assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",first.refresh()),null).statusCode());
            assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,first.access()).statusCode());
            assertEquals(401,call(client,origin,"POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",first.refresh()),null).statusCode());
            assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(1,1,1),host.refreshCounts());
            var second=login(client,origin,credentials.login(),credentials.password());
            assertEquals(200,call(client,origin,"GET","/api/v1/courier-auth/me",null,second.access()).statusCode());
            var revoked=host.revokeAdmission();assertSame(revoked,host.revokeAdmission());assertNotNull(revoked.operationKey());
            assertEquals(1,revoked.after().grants().stream().filter(g->g.state().equals("REVOKED")).count());
            assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,second.access()).statusCode(),"NEXT_PROTECTED_PROFILE_READ_REJECTS_REVOKED_ADMISSION");
            assertEquals(401,call(client,origin,"POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",second.refresh()),null).statusCode());
            assertEquals(new CourierNativeAuthOnlyHttpsHost.RefreshCounts(2,2,2),host.refreshCounts());
            assertTrue(host.identitySnapshot().sessions().stream().allMatch(s->s.revokedAt()!=null));
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length!=1||!Boolean.getBoolean("test.pod.full-application"))throw new IllegalArgumentException("Full packaged JAR and verify or owning Consumer class required");
        // Fail before TLS/cohort construction, not after browser prerequisites or grant activation.
        assertTrue(Files.isRegularFile(Path.of("pom.xml"))&&Files.isDirectory(Path.of("src/main/java/com/elogistic/backend")),"EXACT_BACKEND_WORKING_DIRECTORY_REQUIRED");
        assertTrue(Files.isRegularFile(Path.of(Objects.requireNonNull(System.getProperty("test.pod.full-application-jar")))));assertTrue(Files.isDirectory(Path.of("target/classes")));
        expiryRequested(); // Reject malformed launch settings before provisioning any test subject.
        browserInviteRequested();
        boolean verification="verify".equals(args[0]);
        if(!verification&&System.getProperty("test.pod.native-host-prepared","").isBlank())throw new IllegalArgumentException("External Native requires PREPARED artifact binding before cohort creation");
        CourierNativeAuthOnlyHttpsHost.Consumer consumer;
        if(verification)consumer=CourierNativeAuthOnlyHttpsRuntime::verifyHttp;
        else{if(!args[0].startsWith("com.elogistic.backend.identity.internal.infrastructure."))throw new IllegalArgumentException("Owning test Consumer required");consumer=(CourierNativeAuthOnlyHttpsHost.Consumer)Class.forName(args[0]).getDeclaredConstructor().newInstance();}
        try(var prepared=CourierNativeHttpsPreparation.forRun()){
            IdentityGrantApplicationTests.withCourierNativeAuthOnlyHost((f,driver,login,password,until,identity)->withHost(f,login,password,until,identity,prepared,consumer));
        }
        System.out.println(verification?"AUTH_ONLY_FULL_MAIN_JAR_HTTPS_PG_SOURCE_TEST_PASS_NOT_INSTALLED_NATIVE":"AUTH_ONLY_NATIVE_CONSUMER_RETURNED_IDENTITY_PG_CLEANUP_VERIFIED");
    }
}
