package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.context.support.StandardServletEnvironment;
import org.springframework.web.servlet.config.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Real browser and native HTTPS consumer, actual SMTP/PG producers; no intercepted business API. */
final class WorkforceBrowserRuntime {
    @TestConfiguration(proxyBeanMethods=false) @Import(WorkforceHttpsRuntime.Host.class)
    static class Host {
        @Bean WebMvcConfigurer assets(){return new WebMvcConfigurer(){public void addViewControllers(ViewControllerRegistry routes){for(String path:List.of("/admin","/admin/login","/admin/security/staff"))routes.addViewController(path).setViewName("forward:/index.html");}};}
    }
    static void run(DataSource source,AdminOnboardingPostgresFixture fixture,String rootPassword)throws Exception{
        exercise(source, fixture, rootPassword, null, PostgresTestcontainersSupport.password());
    }

    /** Stop after genuine browser invitation and SMTP activation. Leave Site grants to M0. */
    static UUID inviteForNative(DataSource source, AdminOnboardingPostgresFixture fixture, String rootPassword,
                                String email, String courierPassword) throws Exception {
        return exercise(source, fixture, rootPassword, Objects.requireNonNull(email), courierPassword);
    }

    private static UUID exercise(DataSource source, AdminOnboardingPostgresFixture fixture, String rootPassword,
                                 String nativeEmail, String staffPassword) throws Exception {
        boolean inviteOnly = nativeEmail != null;
        Path web=Path.of("../frontend/web").toAbsolutePath().normalize();assertTrue(Files.isRegularFile(web.resolve("dist-customer/index.html")),"CURRENT_WORKFORCE_BROWSER_BUILD_REQUIRED");
        Path parent=Path.of(Objects.requireNonNull(System.getenv("TASK_C_PRIVATE_DIRECTORY"))).toRealPath(),dir=Files.createDirectory(parent.resolve("workforce-browser-"+UUID.randomUUID()));
        try (AutoCloseable cleanup = inviteOnly ? () -> removeInvitationSecrets(dir) : null) {
            return exerciseInDirectory(source, fixture, rootPassword, nativeEmail, staffPassword, web, dir);
        }
    }

    // Own only the three secrets in this newly created, per-run browser directory.
    // Keep the public certificate, invitation ID and reports available for read-back.
    private static void removeInvitationSecrets(Path directory) throws java.io.IOException {
        java.io.IOException failure = null;
        for (String name : List.of("server.p12", "fixture-login.json", "mail.json")) {
            try {
                Files.deleteIfExists(directory.resolve(name));
            } catch (java.io.IOException error) {
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        if (failure != null) throw failure;
    }

    private static UUID exerciseInDirectory(DataSource source, AdminOnboardingPostgresFixture fixture,
            String rootPassword, String nativeEmail, String staffPassword, Path web, Path dir) throws Exception {
        boolean inviteOnly = nativeEmail != null;
        String storePassword=PostgresTestcontainersSupport.password(),readerPassword=PostgresTestcontainersSupport.password();var cert=AdminBrowserRuntime.certificate(dir,storePassword);String pin=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.getPublicKey().getEncoded()));
        int port;try(var listener=new java.net.ServerSocket()){listener.bind(new InetSocketAddress("127.0.0.1",0));port=listener.getLocalPort();}String origin="https://127.0.0.1:"+port;
        var jdbc = new JdbcTemplate(source);
        UUID station = inviteOnly ? null : WorkforceSiteScopePostgresCases.site(fixture.operationsTestOperator());
        var properties=new HashMap<String,Object>();properties.put("server.address","127.0.0.1");properties.put("server.port",port);properties.put("server.ssl.enabled",true);properties.put("server.ssl.key-store",dir.resolve("server.p12").toUri().toString());properties.put("server.ssl.key-store-type","PKCS12");properties.put("server.ssl.key-store-password",storePassword);properties.put("server.forward-headers-strategy","NONE");
        properties.put("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        properties.put("spring.flyway.enabled",false);properties.put("spring.sql.init.mode","never");properties.put("spring.main.banner-mode","off");properties.put("logging.level.root","WARN");properties.put("server.error.include-message","never");properties.put("server.error.include-stacktrace","never");properties.put("spring.web.resources.static-locations",web.resolve("dist-customer").toUri().toString());properties.put("spring.web.resources.cache.cachecontrol.no-store",true);
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var system=generator.generateKeyPair();var staff=generator.generateKeyPair();
        properties.put("identity.security.issuer","https://system.example.invalid");properties.put("identity.security.audience","system-browser");properties.put("identity.security.current-kid","system-test");properties.put("identity.security.jwk-set",PricingHttpsRuntime.jwk(system,"system-test"));properties.put("identity.security.origin",origin);properties.put("identity.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));
        properties.put("customer.security.issuer","https://staff.example.invalid");properties.put("customer.security.audience","customer-browser");properties.put("customer.security.current-kid","staff-test");properties.put("customer.security.jwk-set",PricingHttpsRuntime.jwk(staff,"staff-test"));properties.put("customer.security.origin",origin);properties.put("customer.security.limiter-hmac",Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password())));properties.putAll(fixture.runtimeSettings());
        properties.put("identity.admin-dashboard.enabled",true);properties.put("identity.admin-dashboard.environment","TEST");properties.put("customer.rollout","SANDBOX");properties.put("identity.workforce-management.enabled",true);for(String purpose:List.of("staff","operations","courier-native")){properties.put("identity."+purpose+".enabled",true);properties.put("identity."+purpose+".environment","TEST");}
        var login = new HashMap<String,Object>();
        String usernameQuery = "SELECT username FROM identity.user_account WHERE id=?";
        login.put("username", jdbc.queryForObject(usernameQuery, String.class, fixture.rootAccount()));
        login.put("password", rootPassword);
        login.put("staffPassword", staffPassword);
        if (inviteOnly) {
            login.put("nativeEmail", nativeEmail);
        } else {
            UUID reader = fixture.admin(Set.of("ADMIN_DASHBOARD_READ"), readerPassword);
            login.put("stationId", station.toString());
            login.put("readerUsername", jdbc.queryForObject(usernameQuery, String.class, reader));
            login.put("readerPassword", readerPassword);
        }
        try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null,120000)){
            Files.writeString(dir.resolve("fixture-login.json"), JsonMapper.builder().build().writeValueAsString(login),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            properties.put("customer.smtp.mode","TEST_LOOPBACK");properties.put("customer.smtp.host","127.0.0.1");properties.put("customer.smtp.port",inbox.port());properties.put("customer.smtp.sender","workforce-sender@example.invalid");properties.put("customer.smtp.approved-sender-domains","example.invalid");
            var env=new StandardServletEnvironment();env.getPropertySources().remove("systemEnvironment");env.getPropertySources().addFirst(new MapPropertySource("owned-workforce-browser",properties));env.setActiveProfiles("identity","postgres","customer");
            var spool=Executors.newSingleThreadScheduledExecutor();var fault=new AtomicReference<Exception>();spool.scheduleWithFixedDelay(()->{try{var messages=inbox.received();if(!messages.isEmpty()&&!Files.exists(dir.resolve("mail.json"))){var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(messages.getFirst()));var token=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));if(!token.find())throw new IllegalStateException("WORKFORCE_BROWSER_SMTP_PROOF_REQUIRED");Files.writeString(dir.resolve("mail.json"),JsonMapper.builder().build().writeValueAsString(Map.of("token",token.group())),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}}catch(Exception failure){fault.compareAndSet(null,failure);}},20,20,TimeUnit.MILLISECONDS);
            try(var host=new SpringApplicationBuilder(Host.class).environment(env).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run()){
                var command=new ProcessBuilder("node",web.resolve("node_modules/@playwright/test/cli.js").toString(),"test","--config",web.resolve("playwright-workforce-runtime.config.ts").toString()).directory(web.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("browser-private.log").toFile());var child=command.environment();child.put("S003_BROWSER_ORIGIN",origin);child.put("S003_BROWSER_CERT",dir.resolve("server-cert.pem").toString());child.put("S003_BROWSER_SPKI",pin);child.put("S003_BROWSER_PRIVATE_DIRECTORY",dir.toString());child.put("NODE_EXTRA_CA_CERTS",dir.resolve("server-cert.pem").toString());child.put("C04_SAFE_REPORT",dir.resolve("safe-browser-results.json").toString());
                child.remove("WORKFORCE_NATIVE_INVITE");
                if (inviteOnly) {
                    child.put("WORKFORCE_NATIVE_INVITE", "true");
                    command.command().addAll(List.of("--grep", "M0 native invitation"));
                }
                var process=command.start();try{assertTrue(process.waitFor(180,TimeUnit.SECONDS),"WORKFORCE_BROWSER_TIMEOUT");assertEquals(0,process.exitValue(),"WORKFORCE_BROWSER_RUNTIME_FAILED");}finally{if(process.isAlive()){process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();assertTrue(process.waitFor(10,TimeUnit.SECONDS),"WORKFORCE_BROWSER_CLEANUP_FAILED");}}
                var report=JsonMapper.builder().build().readTree(Files.readString(dir.resolve("safe-browser-results.json")));assertEquals("passed",report.get("status").asString());assertEquals(inviteOnly ? 1 : 2,report.get("passed").asInt());assertEquals(0,report.get("failed").asInt());assertNull(fault.get(),"WORKFORCE_BROWSER_MAIL_BRIDGE_FAILED");
                if (inviteOnly) {
                    UUID target = UUID.fromString(Files.readString(dir.resolve("native-invited-id.txt")));
                    assertEquals(target, jdbc.queryForObject("SELECT id FROM identity.user_account WHERE email=? " +
                            "AND status='ACTIVE' AND email_verified", UUID.class, nativeEmail));
                    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment " +
                            "WHERE account_id=?", Integer.class, target));
                    return target;
                }
                UUID account=jdbc.queryForObject("SELECT id FROM identity.user_account WHERE email='workforce-browser@example.invalid' AND status='ACTIVE' AND email_verified AND auth_version=6",UUID.class);assertNotNull(account);assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE account_id=? AND site_id=? AND state='REVOKED' AND version=2",Integer.class,account,station));
                return account;
            }finally{spool.shutdownNow();assertTrue(spool.awaitTermination(6,TimeUnit.SECONDS),"WORKFORCE_BROWSER_MAIL_BRIDGE_CLEANUP_FAILED");}
        }
    }
}
