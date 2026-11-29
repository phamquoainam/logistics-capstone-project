package com.elogistic.backend.testsupport;

import com.elogistic.backend.identity.internal.ProductionIdentityHttpConfiguration;
import com.elogistic.backend.identity.internal.ProductionStaffConfiguration;
import com.elogistic.backend.identity.internal.infrastructure.*;
import com.elogistic.backend.identity.internal.web.*;
import com.elogistic.backend.workflow.internal.web.AdminBrowserRuntime;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.security.interfaces.*;
import java.sql.*;
import java.time.Clock;
import java.util.*;
import javax.net.ssl.*;
import org.flywaydb.core.Flyway;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.*;
import org.springframework.core.env.*;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.context.support.StandardServletEnvironment;
import org.springframework.web.servlet.config.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Disposable Docker preview, NOT a production entrypoint. New owned cluster only.
 * Offline setup, runtime and Realm activation are separate explicit commands/containers.
 * No direct account verification/password seed, default password or automatic Realm activation. */
public final class DockerIamLocalRuntime {
    private static final Path BOOT=Path.of("/bootstrap"),RUNTIME=Path.of("/runtime");
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static String phase="ADMISSION";
    @Configuration(proxyBeanMethods=false) @EnableAutoConfiguration
    @Import({ProductionIdentityHttpConfiguration.class,ProductionIdentityReads.class,ProductionIdentityErrors.class,
        com.elogistic.backend.platform.internal.infrastructure.AdminConfigurationReadConfiguration.class,
        com.elogistic.backend.workflow.internal.web.AdminConfigurationHttp.class,
        com.elogistic.backend.workflow.internal.web.AdminDashboardHttp.class,
        com.elogistic.backend.notifications.internal.AdminDashboardConfiguration.class,
        com.elogistic.backend.orders.internal.infrastructure.JdbcAdminShipmentFacts.class,
        com.elogistic.backend.orders.internal.infrastructure.JdbcAdminOversightReads.class,
        com.elogistic.backend.finance.internal.infrastructure.JdbcAdminObligationFacts.class,
        com.elogistic.backend.merchant.internal.infrastructure.AdminApplicationSource.class,
        com.elogistic.backend.dispatch.internal.infrastructure.AdminNetworkSource.class})
    static class Host {
        @Bean WebMvcConfigurer assets(){return new WebMvcConfigurer(){public void addViewControllers(ViewControllerRegistry routes){
            for(String path:List.of("/admin","/admin/login","/admin/activate","/admin/iam/activate","/admin/security/staff","/admin/security","/admin/compliance/privacy","/admin/account","/admin/platform/iam-invitations","/admin/audit/iam","/staff/activate","/staff/login","/staff/cases","/finance"))routes.addViewController(path).setViewName("forward:/index.html");
            routes.addViewController("/admin/platform/configuration").setViewName("forward:/index.html");
            routes.addViewController("/admin/platform/health").setViewName("forward:/index.html");
            routes.addViewController("/").setViewName("redirect:/admin/login");
        }};}
    }
    @Configuration(proxyBeanMethods=false) @Profile("staff-preview")
    @Import(ProductionStaffConfiguration.class) @org.springframework.scheduling.annotation.EnableScheduling
    static class StaffPreviewHost {}
    public static void main(String[] args){
        try{
            String instance=System.getenv("ARGOPOST_IAM_INSTANCE_ID");
            if(!Files.isRegularFile(Path.of("/.dockerenv"))||instance==null||!UUID.fromString(instance).toString().equals(instance)||args.length!=1)throw new IllegalStateException();
            staffMode();
            switch(args[0]){case "secrets"->secrets(instance);case "init"->initialize(instance);case "serve"->serve(instance);case "activate","resend-root","resend-staff","info","configuration-invitation","configuration-limited-invitation"->operator(instance,args[0]);case "health"->health(instance);default->throw new IllegalArgumentException();}
        }catch(Throwable failed){
            String sql="NONE";for(Throwable cause=failed;cause!=null;cause=cause.getCause())if(cause instanceof SQLException error&&error.getSQLState()!=null){sql=error.getSQLState();break;}
            System.err.println("LOCAL_IAM_FAILED phase="+phase+" sqlstate="+sql);System.exit(1);
        }
    }
    private static boolean staffMode(){String value=System.getenv("ARGOPOST_STAFF_PREVIEW");if(value==null)value="false";return parseStaffMode(value);}
    static boolean parseStaffMode(String value){if(!Set.of("true","false").contains(value))throw new IllegalArgumentException("PREVIEW_MODE_INVALID");return value.equals("true");}
    static void requirePreviewMode(boolean requested,boolean stored){if(requested!=stored)throw new IllegalStateException("PREVIEW_MODE_MISMATCH");}
    private static String secret(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    private static String key(){return Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(secret()));}
    private static void write(Path path,String value)throws Exception{Files.writeString(path,value,StandardOpenOption.CREATE_NEW);Files.setPosixFilePermissions(path,java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));}
    private static void secrets(String instance)throws Exception{
        phase="SECRETS";Files.createDirectories(BOOT);
        Path marker=BOOT.resolve("instance");if(Files.exists(marker)){if(!Files.readString(marker).equals(instance)||!Files.isRegularFile(BOOT.resolve("postgres-password")))throw new IllegalStateException();return;}
        write(marker,instance);write(BOOT.resolve("postgres-password"),secret());
        // PostgreSQL's entrypoint can read only this bootstrap secret; the web runtime never mounts it.
        Files.setPosixFilePermissions(BOOT.resolve("postgres-password"),java.nio.file.attribute.PosixFilePermissions.fromString("r--r--r--"));
        System.out.println("LOCAL_IAM_SECRETS_READY");
    }
    private static String url(String database){if(!database.equals("postgres")&&!database.matches("argopost_admin_uat_[a-f0-9]{12}"))throw new IllegalArgumentException();return "jdbc:postgresql://postgres:5432/"+database+"?connectTimeout=3";}
    private static Connection admin(String database)throws Exception{return DriverManager.getConnection(url(database),"postgres",Files.readString(BOOT.resolve("postgres-password")));}
    private static Map<String,String> state()throws Exception{return JSON.readValue(Files.readString(BOOT.resolve("state.json")),new TypeReference<Map<String,String>>(){});}
    private static Properties properties(String instance)throws Exception{
        if(!Files.readString(RUNTIME.resolve("instance")).equals(instance))throw new IllegalStateException();var p=new Properties();try(var in=Files.newInputStream(RUNTIME.resolve("runtime.properties"))){p.load(in);}requirePreviewMode(staffMode(),parseStaffMode(p.getProperty("preview.staff","false")));return p;
    }
    private static void requireBound(Map<String,String> state,String instance)throws Exception{
        if(!instance.equals(state.get("instance")))throw new IllegalStateException();
        requirePreviewMode(staffMode(),parseStaffMode(state.getOrDefault("staffPreview","false")));
        try(var c=DriverManager.getConnection(url(state.get("database")),state.get("runtime"),state.get("runtimePassword"));var query=c.createStatement();var rows=query.executeQuery("SELECT identity.local_admin_environment_matches('LOCAL')")){if(!rows.next()||!rows.getBoolean(1))throw new IllegalStateException();}
        if(staffMode())try(var c=DriverManager.getConnection(url(state.get("database")),state.get("runtime"),state.get("runtimePassword"));var query=c.createStatement();var rows=query.executeQuery("SELECT identity.local_staff_environment_matches('LOCAL')")){if(!rows.next()||!rows.getBoolean(1))throw new IllegalStateException();}
    }
    private static void login(Connection c,String role,String password)throws Exception{
        if(!role.matches("[a-z]+_[a-f0-9]{32}")||!password.matches("[A-Za-z0-9_-]{43}"))throw new IllegalArgumentException();
        try(var s=c.createStatement()){s.execute("CREATE ROLE "+role+" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '"+password+"'");}
    }
    private static void initialize(String instance)throws Exception{
        phase="INIT_LOCK";if(!Files.readString(BOOT.resolve("instance")).equals(instance))throw new IllegalStateException();
        try(var channel=FileChannel.open(BOOT.resolve("setup.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.lock()){
            if(Files.exists(BOOT.resolve("state.json"))){requireBound(state(),instance);properties(instance);System.out.println("LOCAL_IAM_ALREADY_INITIALIZED");return;}
            String suffix=instance.replace("-","");var state=new HashMap<String,String>();
            state.put("staffPreview",Boolean.toString(staffMode()));
            state.put("instance",instance);state.put("database","argopost_admin_uat_"+suffix.substring(0,12));state.put("owner","owner_"+suffix);state.put("migrator","migrator_"+suffix);state.put("runtime","runtime_"+suffix);state.put("adminOperator","admin_"+suffix);state.put("realmOperator","realm_"+suffix);
            for(String field:List.of("migrationPassword","runtimePassword","adminPassword","realmPassword"))state.put(field,secret());
            state.put("realm",UUID.randomUUID().toString());state.put("activationRequest",UUID.randomUUID().toString());
            phase="FRESH_CLUSTER_CHECK";
            try(var c=admin("postgres");var s=c.createStatement()){
                if(c.getMetaData().getDatabaseMajorVersion()!=18)throw new IllegalStateException();
                try(var r=s.executeQuery("SELECT count(*) FROM pg_database WHERE NOT datistemplate AND datname<>'postgres'")){r.next();if(r.getInt(1)!=0)throw new IllegalStateException("NOT_EMPTY");}
                // Exactly the same approved isolated role prerequisites as the owned PG fixtures.
                s.execute("CREATE ROLE "+state.get("owner")+" NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE");
                login(c,state.get("migrator"),state.get("migrationPassword"));login(c,state.get("runtime"),state.get("runtimePassword"));
                s.execute("GRANT "+state.get("owner")+" TO "+state.get("migrator"));StaffRoleTestBootstrap.roles(c,state.get("owner"));
                s.execute("CREATE DATABASE "+state.get("database")+" OWNER "+state.get("owner"));s.execute("REVOKE ALL ON DATABASE "+state.get("database")+" FROM PUBLIC");
                s.execute("GRANT CONNECT ON DATABASE "+state.get("database")+" TO "+state.get("migrator")+","+state.get("runtime"));
            }
            try(var c=admin(state.get("database"));var s=c.createStatement()){
                s.execute("REVOKE ALL ON SCHEMA public FROM PUBLIC");s.execute("CREATE SCHEMA platform AUTHORIZATION "+state.get("owner"));StaffRoleTestBootstrap.database(c,state.get("owner"));
            }
            phase="MIGRATE_V40";
            Flyway.configure().dataSource(url(state.get("database")),state.get("migrator"),state.get("migrationPassword")).initSql("SET ROLE "+state.get("owner")).defaultSchema("platform").schemas("platform").createSchemas(false).locations("classpath:db/migration").placeholders(Map.of("runtimeRole",state.get("runtime"),"identitySystemRealmId",state.get("realm"))).cleanDisabled(true).baselineOnMigrate(false).target("40").load().migrate();
            phase="OFFLINE_OPERATORS";
            try(var c=admin(state.get("database"));var s=c.createStatement()){
                login(c,state.get("adminOperator"),state.get("adminPassword"));login(c,state.get("realmOperator"),state.get("realmPassword"));
                s.execute("GRANT elogistics_local_admin_operator TO "+state.get("adminOperator"));s.execute("GRANT elogistics_local_realm_operator TO "+state.get("realmOperator"));
                s.execute("GRANT CONNECT ON DATABASE "+state.get("database")+" TO "+state.get("adminOperator")+","+state.get("realmOperator"));
            }
            try(var c=DriverManager.getConnection(url(state.get("database")),state.get("adminOperator"),state.get("adminPassword"));var q=c.prepareStatement("SELECT * FROM identity.bind_local_admin_environment(?,?,'LOCAL','Owned Docker IAM preview')")){
                q.setObject(1,UUID.randomUUID());q.setObject(2,UUID.fromString(state.get("realm")));q.execute();
            }
            if(staffMode()){
                phase="FRESH_STAFF_BINDING";
                try(var c=DriverManager.getConnection(url(state.get("database")),state.get("migrator"),state.get("migrationPassword"));var role=c.createStatement()){
                    role.execute("SET ROLE "+state.get("owner"));
                    try(var query=c.prepareStatement("SELECT * FROM identity.bind_local_staff_environment(?,'LOCAL','Owned separate Docker Staff preview')")){query.setObject(1,UUID.randomUUID());query.execute();}
                }
                state.put("staffOperator","staff_"+suffix);state.put("staffPassword",secret());
                try(var c=admin(state.get("database"));var query=c.createStatement()){
                    login(c,state.get("staffOperator"),state.get("staffPassword"));query.execute("GRANT elogistics_local_staff_operator TO "+state.get("staffOperator"));query.execute("GRANT CONNECT ON DATABASE "+state.get("database")+" TO "+state.get("staffOperator"));
                }
            }
            phase="EXTERNAL_TEST_KEYS";Files.createDirectories(RUNTIME);var p=runtimeProperties(state);
            String verifier=key(),encryptor=key();p.setProperty("customer.security.proof-verifier-keys",JSON.writeValueAsString(Map.of("v1",verifier)));p.setProperty("customer.security.current-proof-key","v1");p.setProperty("customer.security.delivery-encryption-keys",JSON.writeValueAsString(Map.of("e1",encryptor)));p.setProperty("customer.security.current-encryption-key","e1");
            String storePassword=secret();AdminBrowserRuntime.certificate(RUNTIME,storePassword);p.setProperty("server.ssl.key-store-password",storePassword);
            phase="PENDING_ROOT_ONLY";var protection=new InvitationProtection(Map.of("v1",Base64.getDecoder().decode(verifier)),"v1",Map.of("e1",Base64.getDecoder().decode(encryptor)),"e1");
            var operator=new DriverManagerDataSource(url(state.get("database")),state.get("realmOperator"),state.get("realmPassword"));
            var receipt=new LocalRealmBootstrapProvisioner(operator,protection).provision(new LocalRealmBootstrapProvisioner.OfflineRealmBootstrap(UUID.randomUUID(),UUID.fromString(state.get("realm")),"Local Docker IAM Root","root-local@example.invalid","Owned disposable Docker preview bootstrap"));state.put("root",receipt.accountId().toString());
            if(staffMode()){
                phase="PENDING_STAFF_ONLY";
                var staffSource=new DriverManagerDataSource(url(state.get("database")),state.get("staffOperator"),state.get("staffPassword"));
                var staff=new LocalSupportStaffProvisioner(staffSource,protection).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Local Docker CSKH Staff","staff-local@example.invalid","Owned separate Docker Staff preview invitation"));
                state.put("staff",staff.accountId().toString());
            }
            // Root must verify its genuine mail invitation. No password/verification/status seed here.
            try(var output=Files.newOutputStream(RUNTIME.resolve("runtime.properties"),StandardOpenOption.CREATE_NEW)){p.store(output,"Disposable IAM LOCAL preview only");}
            write(RUNTIME.resolve("instance"),instance);write(BOOT.resolve("state.json"),JSON.writeValueAsString(state));
            Files.setPosixFilePermissions(RUNTIME.resolve("runtime.properties"),java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            var chown=new ProcessBuilder("chown","-R","1000:1000","/runtime").start();if(chown.waitFor()!=0)throw new IllegalStateException();
            requireBound(state,instance);System.out.println("LOCAL_IAM_INIT_DONE_PENDING_ROOT");
        }
    }
    private static Properties runtimeProperties(Map<String,String> state)throws Exception{
        var p=new Properties();String port=System.getenv("ARGOPOST_IAM_HTTPS_PORT");if(port==null)port="8443";if(!port.matches("[1-9][0-9]{3,4}")||Integer.parseInt(port)>65535)throw new IllegalArgumentException();String origin="https://127.0.0.1:"+port;
        p.setProperty("server.address","0.0.0.0");p.setProperty("server.port","8443");p.setProperty("server.ssl.enabled","true");p.setProperty("server.ssl.key-store","file:/runtime/server.p12");p.setProperty("server.ssl.key-store-type","PKCS12");p.setProperty("server.ssl.enabled-protocols","TLSv1.2,TLSv1.3");p.setProperty("server.forward-headers-strategy","NONE");
        p.setProperty("spring.autoconfigure.exclude","org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration,org.springframework.boot.data.redis.autoconfigure.DataRedisRepositoriesAutoConfiguration,org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration,org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration");
        p.setProperty("spring.flyway.enabled","false");p.setProperty("spring.sql.init.mode","never");p.setProperty("spring.web.resources.static-locations","file:/app/web/");p.setProperty("spring.web.resources.cache.cachecontrol.no-store","true");p.setProperty("spring.main.banner-mode","off");p.setProperty("logging.level.root","WARN");p.setProperty("server.error.include-message","never");p.setProperty("server.error.include-stacktrace","never");
        p.setProperty("preview.database",state.get("database"));p.setProperty("preview.runtime",state.get("runtime"));p.setProperty("preview.runtime-password",state.get("runtimePassword"));
        p.setProperty("preview.staff",Boolean.toString(staffMode()));
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(3072);var pair=generator.generateKeyPair();
        var jwk=new com.nimbusds.jose.jwk.RSAKey.Builder((RSAPublicKey)pair.getPublic()).privateKey((RSAPrivateKey)pair.getPrivate()).keyID("local-preview").algorithm(JWSAlgorithm.RS256).keyUse(KeyUse.SIGNATURE).build();
        p.setProperty("identity.security.jwk-set",new JWKSet(jwk).toString(false));p.setProperty("identity.security.current-kid","local-preview");p.setProperty("identity.security.issuer","https://argopost-local.example.invalid");p.setProperty("identity.security.audience","argopost-local-iam");p.setProperty("identity.security.origin",origin);p.setProperty("identity.security.limiter-hmac",key());
        if(staffMode()){
            var staffPair=generator.generateKeyPair();var staffJwk=new com.nimbusds.jose.jwk.RSAKey.Builder((RSAPublicKey)staffPair.getPublic()).privateKey((RSAPrivateKey)staffPair.getPrivate()).keyID("staff-preview").algorithm(JWSAlgorithm.RS256).keyUse(KeyUse.SIGNATURE).build();
            p.setProperty("customer.security.jwk-set",new JWKSet(staffJwk).toString(false));p.setProperty("customer.security.current-kid","staff-preview");p.setProperty("customer.security.issuer","https://argopost-staff.example.invalid");p.setProperty("customer.security.audience","argopost-local-customer-disabled");p.setProperty("customer.security.limiter-hmac",key());
            p.setProperty("identity.staff.enabled","true");p.setProperty("identity.staff.environment","LOCAL");p.setProperty("identity.staff-directory.enabled","true");
        }
        p.setProperty("identity.admin-dashboard.enabled","true");p.setProperty("identity.admin-dashboard.environment","LOCAL");p.setProperty("identity.admin-onboarding.enabled","true");p.setProperty("identity.admin-invitations.delivery-enabled","true");p.setProperty("identity.local-realm-bootstrap.enabled","true");p.setProperty("identity.iam-onboarding.enabled","true");p.setProperty("identity.iam-onboarding.delivery-enabled","true");
        p.setProperty("customer.rollout","SANDBOX");p.setProperty("customer.security.origin",origin);p.setProperty("customer.smtp.mode","TEST_LOOPBACK");p.setProperty("customer.smtp.host","127.0.0.1");p.setProperty("customer.smtp.port","1025");p.setProperty("customer.smtp.sender","argopost-preview@example.invalid");p.setProperty("customer.smtp.approved-sender-domains","example.invalid");return p;
    }
    private static void serve(String instance)throws Exception{
        phase="SERVE";var p=properties(instance);var values=new HashMap<String,Object>();p.forEach((k,v)->values.put(k.toString(),v));
        String securityEvents=System.getenv("ARGOPOST_SECURITY_EVENTS_PREVIEW");if(securityEvents!=null&&parseStaffMode(securityEvents))values.put("identity.security-events.enabled","true");
        String iamOperations=System.getenv("ARGOPOST_IAM_OPERATIONS_PREVIEW");if(iamOperations!=null&&parseStaffMode(iamOperations))values.put("identity.iam-operations-read.enabled","true");
        String configuration=System.getenv("ARGOPOST_CONFIGURATION_READ_PREVIEW");if(configuration!=null&&parseStaffMode(configuration))values.put("platform.admin-configuration-read.enabled","true");
        var environment=new StandardServletEnvironment();environment.getPropertySources().remove("systemEnvironment");environment.getPropertySources().addFirst(new MapPropertySource("owned-docker-iam",values));environment.setActiveProfiles("identity","postgres");
        var source=new DriverManagerDataSource(url(p.getProperty("preview.database")),p.getProperty("preview.runtime"),p.getProperty("preview.runtime-password"));
        var app=new SpringApplicationBuilder(Host.class);
        if(staffMode()){environment.setActiveProfiles("identity","postgres","customer","staff-preview");app.sources(StaffPreviewHost.class);}
        app.environment(environment).logStartupInfo(false).initializers(c->c.getBeanFactory().registerSingleton("dataSource",source)).run();
    }
    private static void operator(String instance,String action)throws Exception{
        phase="OFFLINE_REALM_COMMAND";var state=state();requireBound(state,instance);var p=properties(instance);
        if(action.equals("info")){
            var result=new LinkedHashMap<String,Object>();result.put("staffPreview",staffMode());
            var jdbc=new org.springframework.jdbc.core.JdbcTemplate(new DriverManagerDataSource(url(state.get("database")),state.get("runtime"),state.get("runtimePassword")));
            result.put("rootUsername",jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,UUID.fromString(state.get("root"))));
            result.put("rootStatus",jdbc.queryForObject("SELECT status FROM identity.user_account WHERE id=?",String.class,UUID.fromString(state.get("root"))));
            if(staffMode()){result.put("staffAccountId",state.get("staff"));result.put("staffEmail","staff-local@example.invalid");result.put("staffStatus",jdbc.queryForObject("SELECT status FROM identity.user_account WHERE id=?",String.class,UUID.fromString(state.get("staff"))));}
            System.out.println(JSON.writeValueAsString(result));return;
        }
        var verifiers=JSON.readValue(p.getProperty("customer.security.proof-verifier-keys"),new TypeReference<Map<String,String>>(){});var encryptors=JSON.readValue(p.getProperty("customer.security.delivery-encryption-keys"),new TypeReference<Map<String,String>>(){});
        var protection=new InvitationProtection(Map.of("v1",Base64.getDecoder().decode(verifiers.get("v1"))),"v1",Map.of("e1",Base64.getDecoder().decode(encryptors.get("e1"))),"e1");
        if(action.equals("configuration-invitation")||action.equals("configuration-limited-invitation")){
            // Only the explicitly owned D8 check opts into this operator capability. User preview launchers never set it.
            if(!instance.equals(System.getenv("ARGOPOST_OWNED_CONFIGURATION_INSTANCE"))||!"true".equals(System.getenv("ARGOPOST_CONFIGURATION_READ_PREVIEW")))throw new IllegalStateException();
            boolean limited=action.equals("configuration-limited-invitation");
            var adminSource=new DriverManagerDataSource(url(state.get("database")),state.get("adminOperator"),state.get("adminPassword"));
            var permissions=limited?Set.of("ADMIN_DASHBOARD_READ"):Set.of("ADMIN_DASHBOARD_READ","ADMIN_TECHNICAL_READ");
            new LocalAdminProvisioner(adminSource,protection).provision(new LocalAdminProvisioner.OfflineAdminProvision(UUID.randomUUID(),UUID.fromString(state.get("realm")),limited?"Owned D8 Limited Admin":"Owned D8 Technical Admin",limited?"d8-limited@example.invalid":"d8-technical@example.invalid",permissions,"Synthetic owned D8 genuine invitation"));
            System.out.println("OWNED_CONFIGURATION_INVITATION_CREATED");return;
        }
        if(action.equals("resend-staff")){
            if(!staffMode())throw new IllegalStateException();
            var staffSource=new DriverManagerDataSource(url(state.get("database")),state.get("staffOperator"),state.get("staffPassword"));
            new LocalSupportStaffProvisioner(staffSource,protection).disposition(new LocalSupportStaffProvisioner.OfflineStaffInvitationDisposition(UUID.randomUUID(),UUID.fromString(state.get("staff")),"RESEND","Owner requests a fresh local Staff invitation"));
            System.out.println("LOCAL_STAFF_INVITATION_REQUEST_CONFIRMED");return;
        }
        var source=new DriverManagerDataSource(url(state.get("database")),state.get("realmOperator"),state.get("realmPassword"));var operator=new LocalRealmBootstrapProvisioner(source,protection);var realm=UUID.fromString(state.get("realm"));
        if(action.equals("activate"))operator.activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.fromString(state.get("activationRequest")),realm,"Owner confirms genuinely verified local Root"));
        else operator.disposition(new LocalRealmBootstrapProvisioner.OfflineRealmInvitationDisposition(UUID.randomUUID(),realm,"RESEND","Owner requests a new local Root invitation"));
        System.out.println("LOCAL_IAM_REALM_COMMAND_CONFIRMED");
    }
    private static void health(String instance)throws Exception{
        phase="HEALTH";var p=properties(instance);var keys=KeyStore.getInstance("PKCS12");try(var in=Files.newInputStream(RUNTIME.resolve("server.p12"))){keys.load(in,p.getProperty("server.ssl.key-store-password").toCharArray());}
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trust.init(keys);var ssl=SSLContext.getInstance("TLS");ssl.init(null,trust.getTrustManagers(),null);
        var client=java.net.http.HttpClient.newBuilder().sslContext(ssl).connectTimeout(java.time.Duration.ofSeconds(3)).build();var response=client.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://127.0.0.1:8443/admin/login")).timeout(java.time.Duration.ofSeconds(5)).GET().build(),java.net.http.HttpResponse.BodyHandlers.discarding());if(response.statusCode()!=200)throw new IllegalStateException();
    }
}
