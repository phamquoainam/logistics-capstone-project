package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.*;
import com.elogistic.backend.identity.internal.web.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual SYSTEM browser authentication, runtime Staff producer, SMTP and native HTTPS consumer on owned PG. */
final class WorkforceHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionIdentityHttpConfiguration.class,ProductionIdentityReads.class,ProductionIdentityErrors.class,ProductionStaffConfiguration.class,ProductionCourierConfiguration.class,ProductionWorkforceConfiguration.class,com.elogistic.backend.dispatch.internal.infrastructure.JdbcWorkforceSiteAssignments.class,com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierSites.class,com.elogistic.backend.workflow.internal.web.WorkforceSitesHttp.class,com.elogistic.backend.workflow.internal.web.CourierSitesHttp.class}) static class Host{}
    static final class Client implements AutoCloseable {
        final String origin;final HttpClient http;final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        Client(String origin,SSLContext tls,boolean browser){this.origin=origin;var builder=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER);if(browser)builder.cookieHandler(cookies);http=builder.build();}
        HttpResponse<String> call(String method,String path,Object body,String token,boolean sameOrigin,Map<String,String> headers)throws Exception{
            var b=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(15));if(token!=null)b.header("Authorization","Bearer "+token);if(sameOrigin)b.header("Origin",origin);headers.forEach(b::header);
            if(body!=null)b.header("Content-Type","application/json");b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body instanceof String raw?raw:JSON.writeValueAsString(body)));
            var response=http.send(b.build(),HttpResponse.BodyHandlers.ofString());cookies.getCookieStore().getCookies().forEach(c->c.setVersion(0));return response;
        }
        String csrf()throws Exception{var response=call("GET","/api/v1/auth/csrf",null,null,false,Map.of());assertEquals(200,response.statusCode());return JSON.readTree(response.body()).get("csrfToken").asString();}
        public void close(){http.close();}
    }
    private static void delivered(JdbcTemplate jdbc,String account,CustomerSmtpTestInbox inbox,int expected)throws Exception{
        // The real Admin host enables scheduled delivery. A manual run may correctly
        // find no lease because that same production worker has already claimed it.
        for(int attempt=0;attempt<100;attempt++){
            if(jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND status='SENT'",Integer.class,UUID.fromString(account))==expected&&inbox.received().size()==expected)return;
            Thread.sleep(50);
        }
        fail("WORKFORCE_COMMITTED_SMTP_DELIVERY_REQUIRED");
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword)throws Exception{
        UUID station=WorkforceSiteScopePostgresCases.site(fixture.operationsTestOperator());
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath(),dir=Files.createDirectory(parent.resolve("workforce-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var cert=AdminBrowserRuntime.certificate(dir,storePassword);var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-test",cert);var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}String origin="https://127.0.0.1:"+port;
        var properties=new HashMap<String,Object>();properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();var staff=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.current-kid","system-test");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));properties.put("identity.security.origin",origin);properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","staff-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(staff,"staff-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));properties.putAll(fixture.runtimeSettings());
        properties.put("identity.admin-dashboard.enabled",true);properties.put("identity.admin-dashboard.environment","TEST");properties.put("customer.rollout","SANDBOX");properties.put("identity.workforce-management.enabled",true);
        for(String purpose:List.of("staff","operations","courier-native")){properties.put("identity."+purpose+".enabled",true);properties.put("identity."+purpose+".environment","TEST");}
        try(var inbox=new CustomerSmtpTestInbox(2,false,false,250,null,120000)){
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","workforce-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var env=new StandardServletEnvironment();env.getPropertySources().remove("systemEnvironment");env.getPropertySources().addFirst(new MapPropertySource("owned-workforce-https",properties));env.setActiveProfiles("identity","postgres","customer");
            try(var host=new SpringApplicationBuilder(Host.class).environment(env).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run();var browser=new Client(origin,tls,true);var nativeClient=new Client(origin,tls,false)){
                var jdbc=new JdbcTemplate(source);String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
                var login=browser.call("POST","/api/v1/auth/login",Map.of("username",username,"password",rootPassword),null,true,Map.of("X-CSRF-Token",browser.csrf()));assertEquals(200,login.statusCode(),"WORKFORCE_SYSTEM_BROWSER_LOGIN");String access=JSON.readTree(login.body()).get("accessToken").asString();
                var empty=browser.call("GET","/api/v1/admin/workforce",null,access,false,Map.of());assertEquals(200,empty.statusCode());assertEquals(0,JSON.readTree(empty.body()).get("items").size());
                String key=UUID.randomUUID().toString(),email="workforce-https@example.invalid";var invitation=Map.of("displayName","Synthetic HTTPS Courier","email",email,"purpose","COURIER","reason","Owned HTTPS invitation");var commandHeaders=Map.of("Idempotency-Key",key);
                assertEquals(401,browser.call("POST","/api/v1/admin/workforce/invitations",invitation,access,false,commandHeaders).statusCode());
                assertEquals(401,browser.call("POST","/api/v1/admin/workforce/invitations",invitation,null,true,commandHeaders).statusCode());
                assertEquals(400,browser.call("POST","/api/v1/admin/workforce/invitations",JSON.writeValueAsString(invitation)+" {}",access,true,commandHeaders).statusCode());
                assertEquals(400,browser.call("POST","/api/v1/admin/workforce/invitations","{\"purpose\":\"SUPPORT\",\"purpose\":\"COURIER\"}",access,true,commandHeaders).statusCode());
                var created=browser.call("POST","/api/v1/admin/workforce/invitations",invitation,access,true,commandHeaders);assertEquals(201,created.statusCode(),"WORKFORCE_RUNTIME_HTTPS_INVITATION");var receipt=JSON.readTree(created.body());String target=receipt.get("targetId").asString();assertEquals("\"v1\"",created.headers().firstValue("ETag").orElse(""));assertFalse(created.body().contains(email));assertFalse(created.body().contains("proof"));
                var replay=browser.call("POST","/api/v1/admin/workforce/invitations",invitation,access,true,commandHeaders);assertEquals(201,replay.statusCode());assertTrue(JSON.readTree(replay.body()).get("replayed").asBoolean());
                var changed=new HashMap<String,String>(invitation);changed.put("reason","Different payload");assertEquals(409,browser.call("POST","/api/v1/admin/workforce/invitations",changed,access,true,commandHeaders).statusCode());
                assertEquals(200,browser.call("GET","/api/v1/admin/workforce-commands/"+key,null,access,false,Map.of()).statusCode());
                var detail=browser.call("GET","/api/v1/admin/workforce/"+target,null,access,false,Map.of());assertEquals(200,detail.statusCode());assertFalse(detail.body().contains(email));
                host.getBean(ProductionCourierComposition.Services.class).delivery().runOne();delivered(jdbc,target,inbox,1);
                var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));var proof=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(proof.find(),"WORKFORCE_GENUINE_SMTP_PROOF_REQUIRED");String courierPassword=PostgresTestcontainersSupport.password();
                assertEquals(204,nativeClient.call("POST","/api/v1/courier-auth/activation",Map.of("token",proof.group(),"password",courierPassword),null,false,Map.of()).statusCode());
                var courierLogin=nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",courierPassword),null,false,Map.of());assertEquals(200,courierLogin.statusCode());var nativeSession=JSON.readTree(courierLogin.body());assertEquals(target,nativeSession.get("accountId").asString());
                assertEquals(401,nativeClient.call("GET","/api/v1/admin/workforce",null,nativeSession.get("accessToken").asString(),false,Map.of()).statusCode());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=?",Integer.class,UUID.fromString(target)));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,UUID.fromString(target)));
                String statePath="/api/v1/admin/workforce/"+target+"/state",disableKey=UUID.randomUUID().toString();var disable=Map.of("state","DISABLED","reason","Owned current Staff suspension");var disableHeaders=Map.of("If-Match","\"v2\"","Idempotency-Key",disableKey);
                assertEquals(428,browser.call("PUT",statePath,disable,access,true,Map.of("Idempotency-Key",disableKey)).statusCode());
                assertEquals(400,browser.call("PUT",statePath,disable,access,true,Map.of("If-Match","W/\"v2\"","Idempotency-Key",disableKey)).statusCode());
                assertEquals(412,browser.call("PUT",statePath,disable,access,true,Map.of("If-Match","\"v1\"","Idempotency-Key",disableKey)).statusCode());
                assertEquals(200,browser.call("PUT",statePath,disable,access,true,disableHeaders).statusCode());assertTrue(JSON.readTree(browser.call("PUT",statePath,disable,access,true,disableHeaders).body()).get("replayed").asBoolean());
                assertEquals(401,nativeClient.call("GET","/api/v1/courier-auth/me",null,nativeSession.get("accessToken").asString(),false,Map.of()).statusCode());
                assertEquals(401,nativeClient.call("POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",nativeSession.get("refreshToken").asString()),null,false,Map.of()).statusCode());
                assertEquals(401,nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",courierPassword),null,false,Map.of()).statusCode());
                assertEquals(200,browser.call("PUT",statePath,Map.of("state","ACTIVE","reason","Owned verified Staff reactivation"),access,true,Map.of("If-Match","\"v3\"","Idempotency-Key",UUID.randomUUID().toString())).statusCode());
                assertEquals(200,nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",courierPassword),null,false,Map.of()).statusCode());
                // Recovery must still extend the original verified activation after a workforce state cycle.
                assertEquals(202,nativeClient.call("POST","/api/v1/courier-auth/recovery",Map.of("email",email),null,false,Map.of()).statusCode());host.getBean(ProductionCourierComposition.Services.class).recoveryDelivery().runOne();delivered(jdbc,target,inbox,2);
                var resetMail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));var resetProof=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(resetMail));assertTrue(resetProof.find(),"WORKFORCE_RECOVERY_SMTP_PROOF_REQUIRED");String recoveredPassword=PostgresTestcontainersSupport.password();
                assertEquals(204,nativeClient.call("POST","/api/v1/courier-auth/recovery/confirm",Map.of("token",resetProof.group(),"password",recoveredPassword),null,false,Map.of()).statusCode());
                assertEquals(200,nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",recoveredPassword),null,false,Map.of()).statusCode());
                assertEquals(200,browser.call("PUT",statePath,disable,access,true,Map.of("If-Match","\"v5\"","Idempotency-Key",UUID.randomUUID().toString())).statusCode());
                assertEquals(6,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,UUID.fromString(target)));assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,UUID.fromString(target)));
                assertEquals(200,browser.call("PUT",statePath,Map.of("state","ACTIVE","reason","Owned site scope acceptance"),access,true,Map.of("If-Match","\"v6\"","Idempotency-Key",UUID.randomUUID().toString())).statusCode());
                var beforeScope=JSON.readTree(nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",recoveredPassword),null,false,Map.of()).body());
                var unassigned=nativeClient.call("GET","/api/v1/courier/sites",null,beforeScope.get("accessToken").asString(),false,Map.of());assertEquals(200,unassigned.statusCode());assertEquals(0,JSON.readTree(unassigned.body()).get("items").size());
                String scopePath="/api/v1/admin/workforce/"+target+"/sites",scopeKey=UUID.randomUUID().toString();Instant scopeFrom=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
                var scopeInput=Map.of("siteId",station.toString(),"permission","SITE_READ","effectiveFrom",scopeFrom.toString(),"effectiveTo",scopeFrom.plusSeconds(3600).toString(),"reason","Owned HTTPS site permission");var scopeHeaders=Map.of("If-Match","\"v7\"","Idempotency-Key",scopeKey);
                var legacySites = browser.call("GET",scopePath,null,access,false,Map.of());
                assertEquals(200, legacySites.statusCode());
                var originalSites = JSON.readTree(legacySites.body());
                assertTrue(originalSites.has("items"));
                assertFalse(originalSites.has("grantablePermissions"));
                var scopedSites = browser.call("GET",scopePath,null,access,false,
                        Map.of("Accept","application/vnd.argopost.workforce-sites.v2+json"));
                assertEquals(200, scopedSites.statusCode());
                var catalog = JSON.readTree(scopedSites.body()).get("grantablePermissions");
                assertTrue(catalog.isArray());
                var codes = catalog.values().stream().map(tools.jackson.databind.JsonNode::asString).toList();
                assertTrue(codes.containsAll(List.of("SITE_READ","DELIVERY_CONFIRM")));
                assertTrue(Collections.disjoint(codes,List.of("STATION_INTAKE","DELIVERY_RELEASE","COD_CASHIER_ASSIGN")));
                assertEquals(201,browser.call("POST",scopePath,scopeInput,access,true,scopeHeaders).statusCode(),"WORKFORCE_GENUINE_HTTPS_SITE_GRANT");
                assertEquals(401,nativeClient.call("GET","/api/v1/courier/sites",null,beforeScope.get("accessToken").asString(),false,Map.of()).statusCode());
                var granted=JSON.readTree(browser.call("GET",scopePath,null,access,false,Map.of()).body()).get("items");assertEquals(1,granted.size());String grantId=granted.get(0).get("id").asString();assertEquals(1,granted.get(0).get("version").asLong());
                var scopedLogin=JSON.readTree(nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",recoveredPassword),null,false,Map.of()).body());
                var scoped=nativeClient.call("GET","/api/v1/courier/sites",null,scopedLogin.get("accessToken").asString(),false,Map.of());assertEquals(200,scoped.statusCode());assertEquals(station.toString(),JSON.readTree(scoped.body()).get("items").get(0).get("id").asString());
                assertFalse(JSON.readTree(scoped.body()).get("items").get(0).has("permissions"));
                var view=Map.of("Accept","application/vnd.argopost.courier-sites.v2+json");
                var actions=nativeClient.call("GET","/api/v1/courier/sites",null,scopedLogin.get("accessToken").asString(),false,view);
                assertEquals(200,actions.statusCode());
                assertEquals("[]",JSON.readTree(actions.body()).get("items").get(0).get("permissions").toString());
                assertEquals(200,browser.call("POST",scopePath+"/"+grantId+"/revoke",Map.of("reason","Owned HTTPS grant revocation"),access,true,Map.of("If-Match","\"v1\"","Idempotency-Key",UUID.randomUUID().toString())).statusCode());
                assertEquals(401,nativeClient.call("GET","/api/v1/courier/sites",null,scopedLogin.get("accessToken").asString(),false,Map.of()).statusCode());
                assertEquals(401,nativeClient.call("GET","/api/v1/courier/sites",null,scopedLogin.get("accessToken").asString(),false,view).statusCode());
                var afterScope=JSON.readTree(nativeClient.call("POST","/api/v1/courier-auth/login",Map.of("email",email,"password",recoveredPassword),null,false,Map.of()).body());assertEquals(0,JSON.readTree(nativeClient.call("GET","/api/v1/courier/sites",null,afterScope.get("accessToken").asString(),false,Map.of()).body()).get("items").size());
                assertTrue(JSON.readTree(browser.call("POST",scopePath,scopeInput,access,true,scopeHeaders).body()).get("replayed").asBoolean());assertEquals(9,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,UUID.fromString(target)));
                var opsInvitation=Map.of("displayName","Synthetic HTTPS Operations","email","workforce-ops-https@example.invalid","purpose","OPERATIONS","reason","Owned pending invitation lifecycle");var opsCreated=browser.call("POST","/api/v1/admin/workforce/invitations",opsInvitation,access,true,Map.of("Idempotency-Key",UUID.randomUUID().toString()));assertEquals(201,opsCreated.statusCode());String opsTarget=JSON.readTree(opsCreated.body()).get("targetId").asString();var lifecycleHeaders=Map.of("If-Match","\"v1\"","Idempotency-Key",UUID.randomUUID().toString());String lifecycle="/api/v1/admin/workforce/"+opsTarget+"/invitation/";
                assertEquals(200,browser.call("POST",lifecycle+"resend",Map.of("reason","Owned HTTPS resend"),access,true,lifecycleHeaders).statusCode());assertTrue(JSON.readTree(browser.call("POST",lifecycle+"resend",Map.of("reason","Owned HTTPS resend"),access,true,lifecycleHeaders).body()).get("replayed").asBoolean());
                assertEquals(200,browser.call("POST",lifecycle+"cancel",Map.of("reason","Owned HTTPS cancellation"),access,true,Map.of("If-Match","\"v1\"","Idempotency-Key",UUID.randomUUID().toString())).statusCode());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND status IN('PENDING','LEASED')",Integer.class,UUID.fromString(opsTarget)));assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=? AND status='DISABLED' AND NOT email_verified",Integer.class,UUID.fromString(opsTarget)));
                assertEquals(204,browser.call("POST","/api/v1/auth/logout",null,null,true,Map.of("X-CSRF-Token",browser.csrf())).statusCode());
                assertEquals(401,browser.call("GET","/api/v1/admin/workforce-commands/"+key,null,access,false,Map.of()).statusCode());
            }
        }
    }
}
