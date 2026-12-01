package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.identity.api.staff.StaffRequestContext;
import com.elogistic.backend.identity.internal.ProductionPricingConfiguration;
import com.elogistic.backend.identity.internal.ProductionPricingComposition;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.time.*;
import java.util.*;
import javax.net.ssl.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.context.support.StandardServletEnvironment;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.*;
import static com.elogistic.backend.identity.internal.infrastructure.LocalPricingCapabilityProvisioner.Profile.R28;

/** Real HTTPS consumer of the production Identity producer, never a tariff publisher. */
final class PricingHttpsRuntime {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionPricingConfiguration.class,Probe.class})
    static class Host {}
    @RestController @Profile("r28-producer-test") static class Probe {
        private final PricingPublicationAdmission admission;private final StaffRequestContext requests;
        Probe(PricingPublicationAdmission admission,@org.springframework.beans.factory.annotation.Qualifier("pricingRequests") StaffRequestContext requests){this.admission=admission;this.requests=requests;}
        @PostMapping("/api/v1/pricing-operations/test-admission") Map<String,Object> command(){
            var request=requests.current();return admission.execute(request.encodedAccess(),request.requestId(),c->{c.require(PricingPublicationPostgresCases.OWN,TARIFF_PUBLISH);c.meaningfulAction();return Map.of("admitted",true,"accountId",c.accountId());});
        }
    }
    private static final class Client implements AutoCloseable {
        final String origin;final HttpClient http;final CookieManager cookies=new CookieManager(null,CookiePolicy.ACCEPT_ALL);
        Client(String origin,SSLContext tls){this.origin=origin;http=HttpClient.newBuilder().sslContext(tls).cookieHandler(cookies).connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();}
        HttpResponse<String> call(String method,String path,Object body,String csrf,String token,boolean expectedOrigin)throws Exception{
            var b=HttpRequest.newBuilder(URI.create(origin+path)).timeout(Duration.ofSeconds(10));
            if(expectedOrigin)b.header("Origin",origin);if(csrf!=null)b.header("X-CSRF-Token",csrf);if(token!=null)b.header("Authorization","Bearer "+token);
            if(path.endsWith("/invitations/accept"))b.header("Idempotency-Key",UUID.randomUUID().toString());
            if(body!=null)b.header("Content-Type","application/json");
            b.method(method,body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            var response=http.send(b.build(),HttpResponse.BodyHandlers.ofString());
            // Use browser-style Cookie pairs; legacy RFC2965 quotes are not the browser transport.
            cookies.getCookieStore().getCookies().forEach(cookie->cookie.setVersion(0));
            return response;
        }
        String csrf()throws Exception{var r=call("GET","/api/v1/pricing-auth/csrf",null,null,null,false);assertEquals(200,r.statusCode(),"PRICING_CSRF_HTTPS");return JSON.readTree(r.body()).get("csrfToken").asString();}
        public void close(){http.close();}
    }
    static String jwk(KeyPair pair,String kid){return new JWKSet(new RSAKey.Builder((RSAPublicKey)pair.getPublic()).privateKey((RSAPrivateKey)pair.getPrivate()).keyID(kid).algorithm(JWSAlgorithm.RS256).keyUse(KeyUse.SIGNATURE).build()).toString(false);}
    static void run(PricingPublicationPostgresCases.Fixture f,KeyPair pair)throws Exception{
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath();Path dir=Files.createDirectory(parent.resolve("pricing-https-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password();var certificate=AdminBrowserRuntime.certificate(dir,storePassword);
        var trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);trust.setCertificateEntry("owned-test",certificate);var trustFactory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trustFactory.init(trust);var tls=SSLContext.getInstance("TLS");tls.init(null,trustFactory.getTrustManagers(),new SecureRandom());
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}String origin="https://127.0.0.1:"+port;
        var properties=new HashMap<String,Object>();
        properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.jwk-set",jwk(system,"system-test"));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","pricing-test");properties.put("customer.security.jwk-set",jwk(pair,"pricing-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.putAll(f.admin.runtimeSettings());properties.put("customer.rollout","SANDBOX");properties.put("identity.pricing-publication.enabled",true);properties.put("identity.pricing-publication.environment","TEST");
        // Inbox starts before Spring/TLS, matching the existing owned HTTPS harness policy.
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","pricing-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-pricing-https",properties));environment.setActiveProfiles("identity","postgres","customer","r28-producer-test");
            try(var host=new SpringApplicationBuilder(Host.class).environment(environment).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",f.source)).run();var client=new Client(origin,tls)){
                var provision=LocalSupportStaffProvisioner.pricing(f.operator,f.admin.protection()).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic HTTPS Pricing staff","https-pricing@example.invalid","Owned R28 HTTPS producer"));
                var services=host.getBean(ProductionPricingComposition.Services.class);assertTrue(services.delivery().runOne());assertFalse(services.delivery().runOne());
                var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.messages().getFirst()));
                var match=java.util.regex.Pattern.compile("proofId=([a-f0-9-]{36})\\s+token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"PRICING_HTTPS_PRIVATE_PROOF_REQUIRED");
                var body=Map.of("proofId",match.group(1),"token",match.group(2),"password",f.password);String csrf=client.csrf();
                assertEquals(403,client.call("POST","/api/v1/pricing-auth/invitations/accept",body,csrf,null,false).statusCode(),"PRICING_ACTIVATION_ORIGIN_REQUIRED");
                var activated=client.call("POST","/api/v1/pricing-auth/invitations/accept",body,csrf,null,true);
                String code=activated.statusCode()==204?"OK":JSON.readTree(activated.body()).path("code").asString();
                assertEquals(204,activated.statusCode(),"PRICING_HTTPS_ACTIVATION_"+(code.matches("[A-Z_]{1,64}")?code:"UNCLASSIFIED"));
                f.capabilities.grant(f.command(provision.accountId(),R28,TARIFF_DRAFT,PricingPublicationPostgresCases.OWN));
                var login=client.call("POST","/api/v1/pricing-auth/login",Map.of("email","https-pricing@example.invalid","password",f.password),client.csrf(),null,true);assertEquals(200,login.statusCode(),"PRICING_HTTPS_LOGIN");
                var cookies=login.headers().allValues("set-cookie");assertTrue(cookies.stream().anyMatch(v->v.startsWith("__Host-argopost.pricing.refresh=")&&v.contains("Secure")&&v.contains("HttpOnly")&&v.contains("SameSite=Strict")));assertTrue(cookies.stream().noneMatch(v->v.contains("elogistics.customer")||v.contains("argopost.ops")));
                String token=JSON.readTree(login.body()).get("accessToken").asString();
                var me=client.call("GET","/api/v1/pricing-auth/me",null,null,token,false);assertEquals(200,me.statusCode(),"PRICING_HTTPS_ME");assertEquals("PRICING",JSON.readTree(me.body()).get("purpose").asString());assertEquals(1,JSON.readTree(me.body()).get("permissions").size());
                assertEquals(401,client.call("GET","/api/v1/pricing-auth/me",null,null,null,false).statusCode(),"PRICING_COOKIE_IS_NOT_BEARER");
                assertEquals(403,client.call("POST","/api/v1/pricing-operations/test-admission",Map.of(),null,token,true).statusCode(),"PRICING_MUTATION_CSRF_REQUIRED");
                assertEquals(403,client.call("POST","/api/v1/pricing-operations/test-admission",Map.of(),client.csrf(),token,true).statusCode(),"PRICING_DRAFT_IS_NOT_PUBLISH");
                f.capabilities.grant(f.command(provision.accountId(),R28,TARIFF_PUBLISH,PricingPublicationPostgresCases.OWN));
                assertEquals(401,client.call("GET","/api/v1/pricing-auth/me",null,null,token,false).statusCode(),"PRICING_NEW_GRANT_REVOKES_OLD_SESSION");
                var again=client.call("POST","/api/v1/pricing-auth/login",Map.of("email","https-pricing@example.invalid","password",f.password),client.csrf(),null,true);assertEquals(200,again.statusCode(),"PRICING_RELOGIN_AFTER_GRANT");token=JSON.readTree(again.body()).get("accessToken").asString();
                assertEquals(200,client.call("POST","/api/v1/pricing-operations/test-admission",Map.of(),client.csrf(),token,true).statusCode(),"PRICING_CURRENT_CALLBACK_HTTPS");
                var refreshed=client.call("POST","/api/v1/pricing-auth/refresh",Map.of(),client.csrf(),null,true);assertEquals(200,refreshed.statusCode(),"PRICING_REFRESH_ROTATES");
                String next=JSON.readTree(refreshed.body()).get("accessToken").asString();
                assertEquals(204,client.call("POST","/api/v1/pricing-auth/logout",Map.of(),client.csrf(),null,true).statusCode(),"PRICING_HTTPS_LOGOUT");
                assertEquals(401,client.call("GET","/api/v1/pricing-auth/me",null,null,next,false).statusCode(),"PRICING_LOGOUT_REVOKES_BEARER");
                assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.local_staff_principal WHERE account_id=? AND purpose='PRICING' AND state='ACTIVE'",Integer.class,provision.accountId()));
                assertEquals(2,f.count("pricing_admission_audit"));
            }
        }
    }
}
