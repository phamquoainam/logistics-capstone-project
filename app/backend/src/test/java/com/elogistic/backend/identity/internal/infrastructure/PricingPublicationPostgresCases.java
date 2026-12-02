package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.api.IdentitySessionCommands;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission;
import com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.CustomerAccessVerifier;
import com.elogistic.backend.identity.internal.web.ProductionAccessTokens;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;
import static com.elogistic.backend.identity.internal.infrastructure.LocalPricingCapabilityProvisioner.Profile.*;
import static com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.*;

/** Real controlled producer/PG/SMTP component checks. No tariff publication claim. */
final class PricingPublicationPostgresCases {
    private final PostgreSQLContainer POSTGRES;
    PricingPublicationPostgresCases(PostgreSQLContainer postgres)throws Exception{POSTGRES=postgres;keys();}
    static final Scope OWN=new Scope("ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A2");
    static final Scope OTHER=new Scope("ROAD_STANDARD","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-B1");
    static KeyPair pair;
    static synchronized void keys()throws Exception{if(pair!=null)return;var g=KeyPairGenerator.getInstance("RSA");g.initialize(3072);pair=g.generateKeyPair();}

    static final class MutableClock extends Clock {
        final AtomicReference<Duration> offset=new AtomicReference<>(Duration.ZERO);
        public ZoneId getZone(){return ZoneOffset.UTC;} public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return Instant.now().plus(offset.get());} void advance(Duration value){offset.updateAndGet(t->t.plus(value));}
    }
    final class Fixture implements AutoCloseable {
        final AdminOnboardingPostgresFixture admin;
        final DataSource source,operator;
        final JdbcTemplate jdbc;
        final LocalPricingCapabilityProvisioner capabilities;
        final Clock clock;
        final ProductionAccessTokens tokens;
        final JdbcPricingPublicationAdmission admission;
        final String password=PostgresTestcontainersSupport.password();
        Fixture()throws Exception{this(Clock.systemUTC());}
        Fixture(Clock clock)throws Exception{this(clock,"latest");}
        Fixture(Clock clock,String migrationTarget)throws Exception{
            this.clock=clock;admin=new AdminOnboardingPostgresFixture(POSTGRES,UUID.randomUUID());
            admin.database().flyway(migrationTarget).migrate();admin.staffOperator();operator=admin.pricingTestOperator();
            source=new DriverManagerDataSource(admin.database().url(),admin.database().runtime(),admin.database().runtimePassword());
            jdbc=new JdbcTemplate(source);capabilities=new LocalPricingCapabilityProvisioner(operator);
            tokens=tokens("argopost-local-pricing-staff",clock);
            // Component-only request adapter; real TLS/Origin/CSRF is verified separately.
            admission=new JdbcPricingPublicationAdmission(source,encoded->{var c=tokens.verify(encoded);return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt());},(request,session)->{},clock,"TEST");
        }
        UUID principal(String email)throws Exception{
            var receipt=LocalSupportStaffProvisioner.pricing(operator,admin.protection()).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic Pricing staff",email,"Owned R28 producer test"));
            try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"pricing-sender@example.invalid",Set.of("example.invalid"),"https://127.0.0.1:5173",true),Clock.systemUTC());
                var worker=StaffInvitationDeliveryWorker.pricing(JdbcInvitationOutbox.pricing(source,admin.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC()),transport,()->true);
                assertTrue(worker.runOne());assertFalse(worker.runOne());
                var messages=inbox.messages();assertEquals(1,messages.size());
                var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(messages.getFirst()));
                var match=java.util.regex.Pattern.compile("proofId=([a-f0-9-]{36})\\s+token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));
                assertTrue(match.find(),"PRICING_PRIVATE_PROOF_REQUIRED");UUID proof=UUID.fromString(match.group(1));assertEquals(receipt.proofId(),proof);
                byte[] raw=match.group(2).getBytes(StandardCharsets.US_ASCII);
                try{
                    assertThrows(IdentityCommandFailure.class,()->new JdbcStaffInvitationActivation(source,admin.protection(),Clock.systemUTC()).accept(proof,raw,password,UUID.randomUUID(),UUID.randomUUID()));
                    JdbcStaffInvitationActivation.pricing(source,admin.protection(),Clock.systemUTC()).accept(proof,raw,password,UUID.randomUUID(),UUID.randomUUID());
                }finally{Arrays.fill(raw,(byte)0);}
            }
            return receipt.accountId();
        }
        IdentitySessions sessions(IdentitySessionStorage storage){return IdentitySessions.staff(new JdbcIdentitySessionStore(source,storage),new ProtectedSessionCredentials(),(operation,request,session,present)->{},clock);}
        IdentitySessionCommands.Result login(String email){return sessions(IdentitySessionStorage.PRICING).loginIdentity(new IdentitySessionCommands.Login(email,password,UUID.randomUUID()));}
        LocalPricingCapabilityProvisioner.Grant command(UUID account,LocalPricingCapabilityProvisioner.Profile profile,Permission permission,Scope scope){return new LocalPricingCapabilityProvisioner.Grant(UUID.randomUUID(),account,profile,permission,scope,clock.instant().minusSeconds(5),clock.instant().plusSeconds(3600),"Owned scoped authority");}
        long count(String table)throws Exception{
            try(var c=admin.database().migrationConnection();var q=c.createStatement()){
                q.execute("SET ROLE identity_staff_writer");try(var r=q.executeQuery("SELECT count(*) FROM identity."+table)){assertTrue(r.next());return r.getLong(1);}
            }
        }
        void fault(String table,boolean enable)throws Exception{admin.database().ownerExecute("SET ROLE identity_staff_writer; ALTER TABLE identity."+table+(enable?" ADD CONSTRAINT r28_injected_failure CHECK(false) NOT VALID":" DROP CONSTRAINT r28_injected_failure"));}
        public void close()throws Exception{
            // Raw PG diagnostics remain inside the already protected, owned test directory.
            try{java.nio.file.Files.writeString(java.nio.file.Path.of(System.getenv("TASK_C_PRIVATE_DIRECTORY")).resolve("r28-private-pg-"+UUID.randomUUID()+".log"),admin.database().container().getLogs());}
            finally{admin.close();}
        }
    }
    static ProductionAccessTokens tokens(String audience,Clock clock){return new ProductionAccessTokens("https://staff.example.invalid",audience,"pricing-test",(RSAPrivateKey)pair.getPrivate(),Map.of("pricing-test",(RSAPublicKey)pair.getPublic()),clock);}
    static void denied(Code code,Runnable action){assertEquals(code,assertThrows(Failure.class,action::run).code());}

    void realHttpsInvitationSessionAndScopedCallback()throws Exception{try(var f=new Fixture()){PricingHttpsRuntime.run(f,pair);}}
    void freshAndV49UpgradePreserveChecksumsAndExposeOnlyExplicitAcl()throws Exception{
        var db=PostgresTestcontainersSupport.database(POSTGRES);assertEquals(48,db.flyway("49").migrate().migrationsExecuted);
        var before=Arrays.stream(db.flyway("49").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        assertEquals(1,db.flyway("50").migrate().migrationsExecuted);db.flyway("50").validate();
        assertEquals(before,Arrays.stream(db.flyway("50").info().applied()).limit(48).map(m->m.getVersion()+":"+m.getChecksum()).toList());assertEquals(0,db.flyway("50").migrate().migrationsExecuted);
        var fresh=PostgresTestcontainersSupport.database(POSTGRES);assertEquals(49,fresh.flyway("50").migrate().migrationsExecuted);fresh.flyway("50").validate();
        try(var c=db.runtimeConnection();var q=c.createStatement();var r=q.executeQuery("SELECT pg_has_role(current_user,'elogistics_local_pricing_operator','MEMBER'),has_table_privilege(current_user,'identity.pricing_capability','SELECT'),has_table_privilege(current_user,'identity.pricing_capability','INSERT'),has_function_privilege(current_user,'identity.issue_local_pricing_capability(uuid,uuid,text,text,text,text,text,text,timestamptz,timestamptz,text)','EXECUTE')")){
            assertTrue(r.next());assertFalse(r.getBoolean(1));assertTrue(r.getBoolean(2));assertFalse(r.getBoolean(3));assertFalse(r.getBoolean(4));
        }
    }
    void genuineSmtpActivationLoginAndExplicitScopeHaveSeparatePurpose()throws Exception{
        try(var f=new Fixture()){
            UUID account=f.principal("pricing@example.invalid");
            try(var login=f.login("pricing@example.invalid")){
                String token=f.tokens.issue(login.access());
                assertEquals("PRICING",f.jdbc.queryForObject("SELECT audience FROM identity.auth_session WHERE id=?",String.class,login.access().sessionId()));
                assertEquals(Boolean.TRUE,f.admission.execute(token,UUID.randomUUID(),c->c.permissions().isEmpty()));
                denied(Code.RESOURCE_NOT_FOUND,()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PUBLISH);return null;}));
                for(var storage:List.of(IdentitySessionStorage.STAFF,IdentitySessionStorage.OPS,IdentitySessionStorage.SYSTEM))assertThrows(IdentityCommandFailure.class,()->f.sessions(storage).loginIdentity(new IdentitySessionCommands.Login("pricing@example.invalid",f.password,UUID.randomUUID())));
                for(String audience:List.of("customer-browser","system-browser","argopost-local-support-staff","argopost-local-operations-staff")){
                    String wrong=tokens(audience,f.clock).issue(login.access());denied(Code.SESSION_INVALID,()->f.admission.execute(wrong,UUID.randomUUID(),Context::accountId));
                }
                f.capabilities.grant(f.command(account,R28,TARIFF_DRAFT,OWN));
                denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),Context::accountId));
            }
            f.capabilities.grant(f.command(account,R28,TARIFF_PUBLISH,OWN));
            try(var login=f.login("pricing@example.invalid")){
                String token=f.tokens.issue(login.access());var idle=f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId());
                assertEquals(account,f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_DRAFT);c.require(OWN,TARIFF_PUBLISH);assertEquals("TEST",c.environment());assertEquals(64,c.permissionVersion().length());return c.accountId();}));
                denied(Code.RESOURCE_NOT_FOUND,()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OTHER,TARIFF_PUBLISH);return null;}));
                assertEquals(idle,f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId()));
            }
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,account));assertEquals(2,f.count("pricing_capability_receipt"));
        }
    }
    void r29CannotPublishAndCanonicalReferencesCannotBeInvented()throws Exception{
        try(var f=new Fixture()){
            UUID account=f.principal("proposal@example.invalid");
            assertThrows(IllegalStateException.class,()->f.capabilities.grant(f.command(account,R29,TARIFF_PUBLISH,OWN)));
            var invented=new Scope("EXPRESS","ARGO-SIM-COVERAGE-1","SIM-A1","SIM-A2");
            assertThrows(IllegalStateException.class,()->f.capabilities.grant(f.command(account,R28,TARIFF_PUBLISH,invented)));
            f.capabilities.grant(f.command(account,R29,TARIFF_PROPOSE,OWN));
            assertThrows(IllegalStateException.class,()->f.capabilities.grant(f.command(account,R28,TARIFF_PUBLISH,OWN)));
            try(var login=f.login("proposal@example.invalid")){
                String token=f.tokens.issue(login.access());f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PROPOSE);return null;});
                denied(Code.AUTHORITY_REQUIRED,()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PUBLISH);return null;}));
                denied(Code.AUTHORITY_REQUIRED,()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_DRAFT);return null;}));
            }
            assertEquals(1,f.count("pricing_capability"));
        }
    }
    void grantRevokeReplayAndReceiptFailureAreAtomic()throws Exception{
        try(var f=new Fixture()){
            UUID account=f.principal("revoke@example.invalid");var command=f.command(account,R28,TARIFF_PUBLISH,OWN);
            assertThrows(IllegalStateException.class,()->new LocalPricingCapabilityProvisioner(f.source).grant(command));
            f.fault("pricing_capability_receipt",true);try{assertThrows(IllegalStateException.class,()->f.capabilities.grant(command));}finally{f.fault("pricing_capability_receipt",false);}
            assertEquals(0,f.count("pricing_capability"));assertEquals(0,f.count("pricing_capability_audit"));
            var receipt=f.capabilities.grant(command);assertFalse(receipt.replayed());assertTrue(f.capabilities.grant(command).replayed());
            try(var login=f.login("revoke@example.invalid")){
                String token=f.tokens.issue(login.access());var revoke=new LocalPricingCapabilityProvisioner.Revoke(UUID.randomUUID(),receipt.capabilityId(),1,"Owned revoke");
                f.fault("pricing_capability_receipt",true);try{assertThrows(IllegalStateException.class,()->f.capabilities.revoke(revoke));}finally{f.fault("pricing_capability_receipt",false);}
                f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PUBLISH);return null;});
                assertEquals(2,f.capabilities.revoke(revoke).version());assertTrue(f.capabilities.revoke(revoke).replayed());
                denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),Context::accountId));
                assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE id=? AND revoked_at IS NOT NULL",Integer.class,login.access().sessionId()));
            }
            try(var login=f.login("revoke@example.invalid")){assertEquals(Boolean.TRUE,f.admission.execute(f.tokens.issue(login.access()),UUID.randomUUID(),c->c.permissions().isEmpty()));}
            assertEquals(2,f.count("pricing_capability_receipt"));assertEquals(2,f.count("pricing_capability_audit"));
        }
    }
    void contextLifetimeSuspensionExpiryAndMandatoryAuditFailClosed()throws Exception{
        var clock=new MutableClock();
        try(var f=new Fixture(clock)){
            UUID account=f.principal("lifetime@example.invalid");f.capabilities.grant(f.command(account,R28,TARIFF_PUBLISH,OWN));
            try(var login=f.login("lifetime@example.invalid")){
                String token=f.tokens.issue(login.access());
                var escaped=f.admission.execute(token,UUID.randomUUID(),c->{
                    f.admission.requireCurrent(c,TransactionSynchronizationManager.getResource(f.source));
                    denied(Code.SESSION_INVALID,()->f.admission.requireCurrent(c,new Object()));
                    denied(Code.SESSION_INVALID,()->f.admission.requireCurrent(org.mockito.Mockito.mock(Context.class)));
                    var suspended=new TransactionTemplate(new JdbcTransactionManager(f.source));suspended.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                    denied(Code.SESSION_INVALID,()->suspended.execute(status->{f.admission.requireCurrent(c);return null;}));
                    denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),Context::accountId));
                    return c;
                });denied(Code.SESSION_INVALID,()->f.admission.requireCurrent(escaped));denied(Code.SESSION_INVALID,escaped::accountId);
                long before=f.count("pricing_admission_audit");
                var activity=f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId());
                f.fault("pricing_admission_audit",true);try{denied(Code.SERVICE_UNAVAILABLE,()->f.admission.execute(token,UUID.randomUUID(),c->{c.meaningfulAction();return c.accountId();}));}finally{f.fault("pricing_admission_audit",false);}
                assertEquals(before,f.count("pricing_admission_audit"));
                assertEquals(activity,f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId()));
                denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),c->{
                    c.require(OWN,TARIFF_PUBLISH);
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){clock.advance(Duration.ofMinutes(16));}});
                    return c.accountId();
                }));assertEquals(before,f.count("pricing_admission_audit"));
            }
        }
        var capabilityClock=new MutableClock();
        try(var f=new Fixture(capabilityClock)){
            UUID account=f.principal("capability-expiry@example.invalid");
            var command=f.command(account,R28,TARIFF_PUBLISH,OWN);
            f.capabilities.grant(new LocalPricingCapabilityProvisioner.Grant(command.operationId(),account,command.profile(),command.permission(),OWN,command.from(),capabilityClock.instant().plusSeconds(60),command.reason()));
            try(var login=f.login("capability-expiry@example.invalid")){
                String token=f.tokens.issue(login.access());long before=f.count("pricing_admission_audit");
                denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),c->{
                    c.require(OWN,TARIFF_PUBLISH);
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return Integer.MIN_VALUE;}public void beforeCommit(boolean readOnly){capabilityClock.advance(Duration.ofSeconds(61));}});
                    return c.accountId();
                }));
                assertEquals(before,f.count("pricing_admission_audit"));
                assertDoesNotThrow(()->f.tokens.verify(token));
                assertEquals(account,f.admission.execute(token,UUID.randomUUID(),Context::accountId));
                denied(Code.RESOURCE_NOT_FOUND,()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PUBLISH);return null;}));
                assertEquals(before+1,f.count("pricing_admission_audit"));
            }
        }
    }
    void concurrentRevokeSerializesAfterCurrentCallbackCommit()throws Exception{
        try(var f=new Fixture()){
            UUID account=f.principal("concurrent@example.invalid");var receipt=f.capabilities.grant(f.command(account,R28,TARIFF_PUBLISH,OWN));
            try(var login=f.login("concurrent@example.invalid")){
                String token=f.tokens.issue(login.access());var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var started=new CountDownLatch(1);var pool=Executors.newFixedThreadPool(2);
                try{
                    var read=pool.submit(()->f.admission.execute(token,UUID.randomUUID(),c->{c.require(OWN,TARIFF_PUBLISH);entered.countDown();try{if(!release.await(5,TimeUnit.SECONDS))throw new IllegalStateException("R28_TEST_RELEASE_TIMEOUT");}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("R28_TEST_INTERRUPTED");}return c.accountId();}));
                    assertTrue(entered.await(5,TimeUnit.SECONDS));
                    var revoke=pool.submit(()->{started.countDown();return f.capabilities.revoke(new LocalPricingCapabilityProvisioner.Revoke(UUID.randomUUID(),receipt.capabilityId(),1,"Concurrent revoke"));});
                    assertTrue(started.await(5,TimeUnit.SECONDS));assertThrows(TimeoutException.class,()->revoke.get(150,TimeUnit.MILLISECONDS));
                    release.countDown();assertEquals(account,read.get(5,TimeUnit.SECONDS));assertEquals(2,revoke.get(5,TimeUnit.SECONDS).version());
                    denied(Code.SESSION_INVALID,()->f.admission.execute(token,UUID.randomUUID(),Context::accountId));
                }finally{release.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(6,TimeUnit.SECONDS));}
            }
        }
    }
}
