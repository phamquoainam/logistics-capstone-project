package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.internal.ProductionIdentityHttpConfiguration;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import org.springframework.web.servlet.config.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Real production-path Spring/TLS, owned PG and protected SMTP. No API mocks or developer resources. */
final class IamBrowserRuntime {
    @TestConfiguration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionIdentityHttpConfiguration.class,ProductionIdentityReads.class,ProductionIdentityErrors.class})
    static class Host {
        @Bean WebMvcConfigurer assets(){return new WebMvcConfigurer(){public void addViewControllers(ViewControllerRegistry routes){for(String path:List.of("/admin","/admin/login","/admin/security/staff","/admin/iam/activate"))routes.addViewController(path).setViewName("forward:/index.html");}};}
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword)throws Exception{
        run(source,fixture,rootPassword,false);
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword,boolean staffDirectory)throws Exception{
        Path web=Path.of("../frontend/web").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")),"CURRENT_CUSTOMER_BUILD_REQUIRED");
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath(),dir=Files.createDirectory(parent.resolve("iam-browser-"+UUID.randomUUID()));
        String storePassword=PostgresTestcontainersSupport.password(),memberPassword=PostgresTestcontainersSupport.password();
        var cert=AdminBrowserRuntime.certificate(dir,storePassword);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
        int port;try(var socket=new java.net.ServerSocket()){socket.bind(new InetSocketAddress("127.0.0.1",0));port=socket.getLocalPort();}String origin="https://127.0.0.1:"+port;
        var properties=new HashMap<String,Object>();
        properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");properties.put("spring.web.resources.static-locations",web.resolve("dist-customer").toUri().toString());properties.put("spring.web.resources.cache.cachecontrol.no-store",true);
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var pair=generator.generateKeyPair();
        var jwk=new com.nimbusds.jose.jwk.RSAKey.Builder((RSAPublicKey)pair.getPublic()).privateKey((RSAPrivateKey)pair.getPrivate()).keyID("iam-test").algorithm(JWSAlgorithm.RS256).keyUse(KeyUse.SIGNATURE).build();
        properties.put("identity.security.issuer","https://identity.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.current-kid","iam-test");properties.put("identity.security.jwk-set",new JWKSet(jwk).toString(false));properties.put("identity.security.origin",origin);properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.put("identity.admin-dashboard.enabled",true);properties.put("identity.admin-dashboard.environment","TEST");properties.put("customer.rollout","SANDBOX");properties.put("customer.security.origin",origin);properties.putAll(fixture.runtimeSettings());
        properties.put("identity.iam-onboarding.enabled",true);properties.put("identity.iam-onboarding.delivery-enabled",true);
        properties.put("identity.iam-operations-read.enabled",true);
        properties.put("identity.staff-directory.enabled",staffDirectory);
        var jdbc=new JdbcTemplate(source);String rootUsername=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
        var loginFixture=new HashMap<String,Object>();loginFixture.putAll(Map.of("username",rootUsername,"password",rootPassword,"memberPassword",memberPassword,"staffDirectory",staffDirectory));
        if(staffDirectory)loginFixture.put("staffAccountId",jdbc.queryForObject("SELECT account_id::text FROM identity.local_staff_principal WHERE purpose='SUPPORT' AND state='ACTIVE' AND environment='TEST'",String.class));
        Files.writeString(dir.resolve("fixture-login.json"),JsonMapper.builder().build().writeValueAsString(loginFixture),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        try(var inbox=new CustomerSmtpTestInbox(2,false,false,250,null,120000)){
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","iam-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-iam-https",properties));environment.setActiveProfiles("identity","postgres");
            var fault=new AtomicReference<String>();var spool=Executors.newSingleThreadScheduledExecutor();
            try(var host=new SpringApplicationBuilder(Host.class).environment(environment).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run()){
                // Test-only inbox bridge: actual received SMTP bytes -> private files, never an application endpoint.
                spool.scheduleWithFixedDelay(()->{try{var messages=inbox.received();for(int n=0;n<messages.size();n++){
                    Path file=dir.resolve("mail-"+n+".json");if(Files.exists(file))continue;
                    var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(messages.get(n)));
                    if(mail.getAllRecipients().length!=1||!"iam-browser@example.invalid".equals(mail.getAllRecipients()[0].toString()))throw new IllegalStateException();
                    var link=java.util.regex.Pattern.compile(java.util.regex.Pattern.quote(origin)+"/admin/iam/activate#token=v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));if(!link.find())throw new IllegalStateException();
                    Files.writeString(file,JsonMapper.builder().build().writeValueAsString(Map.of("link",link.group())),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                }}catch(Exception failure){fault.set("IAM_INBOX_BRIDGE_FAILED");}},0,100,TimeUnit.MILLISECONDS);
                var command=new ProcessBuilder("node",web.resolve("node_modules/@playwright/test/cli.js").toString(),"test","--config",web.resolve("playwright-iam-runtime.config.ts").toString()).directory(web.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("browser-private.log").toFile());
                if(System.getenv("NODE_OPTIONS")!=null&&!System.getenv("NODE_OPTIONS").isBlank())throw new IllegalStateException("UNTRUSTED_NODE_OPTIONS");
                var child=command.environment();child.keySet().removeIf(k->k.startsWith("PG_")||k.startsWith("IDENTITY_")||k.startsWith("CUSTOMER_")||k.startsWith("AWS_")||k.startsWith("SMTP_")||k.startsWith("GMAIL_")||Set.of("GITHUB_TOKEN","ACTIONS_RUNTIME_TOKEN","ACTIONS_ID_TOKEN_REQUEST_TOKEN").contains(k));
                child.put("S003_BROWSER_ORIGIN",origin);child.put("S003_BROWSER_CERT",dir.resolve("server-cert.pem").toString());child.put("S003_BROWSER_SPKI",pin);child.put("S003_BROWSER_PRIVATE_DIRECTORY",dir.toString());child.put("NODE_EXTRA_CA_CERTS",dir.resolve("server-cert.pem").toString());child.put("C04_SAFE_REPORT",dir.resolve("safe-browser-results.json").toString());
                var process=command.start();try{assertTrue(process.waitFor(180,TimeUnit.SECONDS),"IAM_BROWSER_TIMEOUT");assertEquals(0,process.exitValue(),"IAM_BROWSER_RUNTIME_FAILED");}finally{if(process.isAlive()){process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();assertTrue(process.waitFor(10,TimeUnit.SECONDS),"IAM_BROWSER_CLEANUP_FAILED");}}
                var result=JsonMapper.builder().build().readTree(Files.readString(dir.resolve("safe-browser-results.json")));assertEquals("passed",result.get("status").asString());assertEquals(1,result.get("passed").asInt());assertEquals(0,result.get("failed").asInt());assertNull(fault.get(),"IAM_INBOX_BRIDGE_UNAVAILABLE");assertEquals(2,inbox.received().size());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.user_account WHERE username='synthetic.iam.browser' AND status='ACTIVE' AND email_verified",Integer.class));
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry e JOIN identity.user_account a ON a.id=e.target_id WHERE a.username='synthetic.iam.browser' AND e.event_type='IDENTITY_INVITATION_ACCEPTED'",Integer.class));
            }finally{spool.shutdownNow();assertTrue(spool.awaitTermination(6,TimeUnit.SECONDS),"IAM_INBOX_BRIDGE_CLEANUP_FAILED");}
        }
    }
}
