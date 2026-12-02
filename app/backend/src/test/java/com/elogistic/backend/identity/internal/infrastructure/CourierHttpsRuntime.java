package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.ProductionCourierConfiguration;
import com.elogistic.backend.identity.internal.ProductionCourierComposition;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.context.support.StandardServletEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Actual TLS server, SMTP and PostgreSQL with native JSON; no emulator/secure-store claim. */
final class CourierHttpsRuntime{
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionCourierConfiguration.class,com.elogistic.backend.dispatch.internal.infrastructure.JdbcCourierSites.class,com.elogistic.backend.workflow.internal.web.CourierSitesHttp.class}) static class Host{}
    private static HttpResponse<String> call(HttpClient client,String origin,String method,String path,Object body,String token,String extra,String value)throws Exception{
        var request=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
        if(token!=null)request.header("Authorization","Bearer "+token);if(extra!=null)request.header(extra,value);if(body!=null)request.header("Content-Type","application/json");
        request.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        assertTrue(response.headers().allValues("Set-Cookie").isEmpty(),"NATIVE_HAS_NO_COOKIE");assertEquals("no-store",response.headers().firstValue("Cache-Control").orElse(""));return response;
    }
    static void run(CourierNativePostgresCases.Fixture f,KeyPair pair)throws Exception{
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();Path dir=Files.createDirectory(parent.resolve("courier-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var certificate=AdminBrowserRuntime.certificate(dir,storePassword);
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-test",certificate);var trustFactory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trustFactory.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,trustFactory.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}String origin="https://127.0.0.1:"+port;
        var properties=new HashMap<String,Object>();
        properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","pricing-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(pair,"pricing-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.putAll(f.admin.runtimeSettings());properties.put("customer.rollout","SANDBOX");properties.put("identity.courier-native.enabled",true);properties.put("identity.courier-native.environment","TEST");
        try(var inbox=new CustomerSmtpTestInbox(2,false,false,250,null,120000)){
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","courier-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-courier-https",properties));environment.setActiveProfiles("identity","postgres","customer","courier-producer-test");
            try(var host=new SpringApplicationBuilder(Host.class).environment(environment).logStartupInfo(false).initializers(c->{c.getBeanFactory().registerSingleton("dataSource",f.source);c.getBeanFactory().registerSingleton("identityHttpClock",Clock.systemUTC());}).run();var client=HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()){
                var receipt=f.provision("native-https@example.invalid");var services=host.getBean(ProductionCourierComposition.Services.class);assertTrue(services.delivery().runOne());
                var activation=Map.of("token",f.invitation(inbox),"password",f.password);
                assertEquals(403,call(client,origin,"POST","/api/v1/courier-auth/activation",activation,null,"Origin",origin).statusCode());
                assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/activation",activation,null,null,null).statusCode());
                var credentials=Map.of("email","native-https@example.invalid","password",f.password);
                assertEquals(403,call(client,origin,"POST","/api/v1/courier-auth/login",credentials,null,"Cookie","ignored=1").statusCode());
                var login=call(client,origin,"POST","/api/v1/courier-auth/login",credentials,null,null,null);assertEquals(200,login.statusCode(),"COURIER_GENUINE_HTTPS_LOGIN");var session=JSON.readTree(login.body());String token=session.get("accessToken").asString();
                assertEquals(receipt.accountId().toString(),session.get("accountId").asString());assertEquals(200,call(client,origin,"GET","/api/v1/courier-auth/me",null,token,null,null).statusCode());
                var sites=call(client,origin,"GET","/api/v1/courier/sites",null,token,null,null);assertEquals(200,sites.statusCode(),"CURRENT_UNASSIGNED_COURIER_SITES");assertEquals(0,JSON.readTree(sites.body()).get("items").size());
                assertEquals(400,call(client,origin,"GET","/api/v1/courier/sites?actor=SYSTEM",null,token,null,null).statusCode());
                assertEquals(403,call(client,origin,"GET","/api/v1/courier/sites",null,token,"Cookie","ignored=1").statusCode());
                assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,null,null,null).statusCode());
                assertEquals(400,call(client,origin,"GET","/api/v1/courier-auth/me?actor=SYSTEM",null,token,null,null).statusCode());
                String refresh=session.get("refreshToken").asString();var rotated=call(client,origin,"POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",refresh),null,null,null);assertEquals(200,rotated.statusCode());var next=JSON.readTree(rotated.body());
                assertEquals(401,call(client,origin,"POST","/api/v1/courier-auth/refresh",Map.of("refreshToken",refresh),null,null,null).statusCode());assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,next.get("accessToken").asString(),null,null).statusCode());
                var again=JSON.readTree(call(client,origin,"POST","/api/v1/courier-auth/login",credentials,null,null,null).body());assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",again.get("refreshToken").asString()),null,null,null).statusCode());assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,again.get("accessToken").asString(),null,null).statusCode());
                assertEquals(2,f.jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND audience='COURIER' AND revoked_at IS NOT NULL",Integer.class,receipt.accountId()));
                assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,receipt.accountId()));
                var recoverySession=JSON.readTree(call(client,origin,"POST","/api/v1/courier-auth/login",credentials,null,null,null).body());String old=recoverySession.get("accessToken").asString();
                assertEquals(202,call(client,origin,"POST","/api/v1/courier-auth/recovery",Map.of("email","absent-native@example.invalid"),null,null,null).statusCode());
                assertEquals(202,call(client,origin,"POST","/api/v1/courier-auth/recovery",Map.of("email","native-https@example.invalid"),null,null,null).statusCode());assertTrue(services.recoveryDelivery().runOne());
                String nextPassword=PostgresTestcontainersSupport.password();var reset=Map.of("token",f.invitation(inbox),"password",nextPassword);
                assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/recovery/confirm",reset,null,null,null).statusCode(),"COURIER_GENUINE_HTTPS_RECOVERY");
                assertEquals(401,call(client,origin,"GET","/api/v1/courier-auth/me",null,old,null,null).statusCode());
                var recovered=call(client,origin,"POST","/api/v1/courier-auth/login",Map.of("email","native-https@example.invalid","password",nextPassword),null,null,null);assertEquals(200,recovered.statusCode());
                var finalSession=JSON.readTree(recovered.body());assertEquals(204,call(client,origin,"POST","/api/v1/courier-auth/logout",Map.of("refreshToken",finalSession.get("refreshToken").asString()),null,null,null).statusCode());
                assertEquals(4,f.jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND audience='COURIER' AND revoked_at IS NOT NULL",Integer.class,receipt.accountId()));
                assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.command_receipt WHERE target_id=? AND operation='confirmCourierRecovery'",Integer.class,receipt.accountId()));
                assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.action_proof WHERE account_id=? AND purpose='RECOVERY' AND consumed_at IS NOT NULL AND expires_at=created_at+INTERVAL '15 minutes'",Integer.class,receipt.accountId()));
            }
        }
    }
}
