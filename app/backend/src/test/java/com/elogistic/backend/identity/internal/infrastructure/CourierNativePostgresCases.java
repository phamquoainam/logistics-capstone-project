package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.api.staff.CourierAdmission;
import com.elogistic.backend.identity.internal.ProductionCourierComposition;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.identity.internal.web.ProductionAccessTokens;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Owned PG18/SMTP checks. MockMvc secure metadata alone is not genuine native HTTPS acceptance. */
final class CourierNativePostgresCases {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private final PostgreSQLContainer container;
    CourierNativePostgresCases(PostgreSQLContainer container)throws Exception{this.container=container;PricingPublicationPostgresCases.keys();}
    final class Fixture implements AutoCloseable{
        final AdminOnboardingPostgresFixture admin;
        final DataSource source,operator;
        final JdbcTemplate jdbc;
        final String password=PostgresTestcontainersSupport.password();
        final Clock clock;
        final ProductionAccessTokens tokens;
        Fixture()throws Exception{this(Clock.systemUTC());}
        Fixture(Clock clock)throws Exception{this(clock,"latest");}
        Fixture(Clock clock,String target)throws Exception{
            this.clock=clock;admin=new AdminOnboardingPostgresFixture(container,UUID.randomUUID());
            admin.database().flyway(target).migrate();admin.staffOperator();operator=admin.courierTestOperator();
            source=new DriverManagerDataSource(admin.database().url(),admin.database().runtime(),admin.database().runtimePassword());jdbc=new JdbcTemplate(source);
            tokens=PricingPublicationPostgresCases.tokens("COURIER",clock);
        }
        IdentitySessions sessions(IdentitySessionStorage storage){return IdentitySessions.staff(new JdbcIdentitySessionStore(source,storage),new ProtectedSessionCredentials(),(op,request,session,present)->{},clock);}
        LocalSupportStaffProvisioner.OfflineStaffProvisionReceipt provision(String email){return LocalSupportStaffProvisioner.courier(operator,admin.protection()).provision(new LocalSupportStaffProvisioner.OfflineStaffProvision(UUID.randomUUID(),"Synthetic native Courier",email,"Owned Courier producer verification"));}
        String invitation(CustomerSmtpTestInbox inbox)throws Exception{
            var received=inbox.received();assertFalse(received.isEmpty(),"COURIER_SMTP_MESSAGE_REQUIRED");
            var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(received.getLast()));
            var match=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"COURIER_SMTP_PROOF_REQUIRED");return match.group();
        }
        SmtpCustomerDelivery transport(CustomerSmtpTestInbox inbox){return new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"courier-sender@example.invalid",Set.of("example.invalid"),"https://courier.example.invalid",true),Clock.systemUTC());}
        ProductionCourierComposition.Services services(CustomerSmtpTestInbox inbox){byte[] secret=Base64.getUrlDecoder().decode(PostgresTestcontainersSupport.password());try{return ProductionCourierComposition.create(source,tokens,admin.protection(),new JdbcIdentityRateLimiter(source,secret),transport(inbox),clock,()->true);}finally{Arrays.fill(secret,(byte)0);}}
        UUID active(String email)throws Exception{
            var receipt=provision(email);try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                var worker=StaffInvitationDeliveryWorker.courier(JdbcInvitationOutbox.courier(source,admin.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC()),transport(inbox),()->true);assertTrue(worker.runOne());
                try(var proof=CourierProofEnvelope.parse(invitation(inbox))){assertEquals(receipt.proofId(),proof.proofId());byte[] raw=proof.verifier();try{JdbcStaffInvitationActivation.courier(source,admin.protection(),clock).accept(proof.proofId(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            }return receipt.accountId();
        }
        public void close()throws Exception{admin.close();}
    }
    void realHttpsSessionLifecycle()throws Exception{try(var f=new Fixture()){CourierHttpsRuntime.run(f,PricingPublicationPostgresCases.pair);}}
    void freshUpgradeAndPurposeAcl()throws Exception{
        // Preserve a genuine pre-Courier Pricing principal/grant/session across V52.
        var pricing=new PricingPublicationPostgresCases(container);
        try(var f=pricing.new Fixture(Clock.systemUTC(),"50")){
            UUID account=f.principal("pre-native-pricing@example.invalid");
            f.capabilities.grant(f.command(account,LocalPricingCapabilityProvisioner.Profile.R28,com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.TARIFF_DRAFT,PricingPublicationPostgresCases.OWN));
            try(var session=f.login("pre-native-pricing@example.invalid")){
                String encoded=f.tokens.issue(session.access());long version=f.jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Long.class,account);
                // Keep the exact upgrade inventory current through frozen V79.
                assertEquals(ReviewedMigrationBaseline.pendingAfter("50"),f.admin.database().flyway("latest").migrate().migrationsExecuted);f.admin.database().flyway("latest").validate();
                assertEquals(version,f.jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Long.class,account));
                assertEquals(account,f.admission.execute(encoded,UUID.randomUUID(),context->{context.require(PricingPublicationPostgresCases.OWN,com.elogistic.backend.identity.api.pricing.PricingPublicationAdmission.Permission.TARIFF_DRAFT);return context.accountId();}));
                assertEquals(1,f.count("pricing_capability"));
            }
        }
        var db=PostgresTestcontainersSupport.database(container);assertEquals(49,db.flyway("50").migrate().migrationsExecuted);
        var before=Arrays.stream(db.flyway("50").info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
        assertEquals(ReviewedMigrationBaseline.pendingAfter("50"),db.flyway("latest").migrate().migrationsExecuted);db.flyway("latest").validate();
        assertEquals(before,Arrays.stream(db.flyway("latest").info().applied()).limit(49).map(m->m.getVersion()+":"+m.getChecksum()).toList());assertEquals(0,db.flyway("latest").migrate().migrationsExecuted);
        try(var c=db.runtimeConnection();var q=c.createStatement();var r=q.executeQuery("SELECT pg_has_role(current_user,'elogistics_local_courier_operator','MEMBER'),has_function_privilege(current_user,'identity.provision_local_courier_staff(uuid,text,text,text)','EXECUTE'),has_function_privilege(current_user,'identity.accept_local_courier_staff_invitation(uuid,uuid,bytea,text,uuid)','EXECUTE')")){
            assertTrue(r.next());assertFalse(r.getBoolean(1));assertFalse(r.getBoolean(2));assertTrue(r.getBoolean(3));
        }
    }
    void smtpActivationJsonSessionsAndReplay()throws Exception{
        try(var f=new Fixture();var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
            var services=f.services(inbox);MockMvc mvc=MockMvcBuilders.standaloneSetup(new Object()).addFilters(services.guard()).build();
            var receipt=f.provision("native@example.invalid");assertTrue(services.delivery().runOne());assertFalse(services.delivery().runOne());String envelope=f.invitation(inbox);
            var activation=Map.of("token",envelope,"password",f.password);
            for(String header:List.of("Origin","Cookie","Authorization"))assertEquals(403,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/courier-auth/activation").secure(true).header(header,"rejected").contentType("application/json").content(JSON.writeValueAsString(activation))).andReturn().getResponse().getStatus());
            assertEquals(204,post(mvc,"activation",activation).getStatus());assertEquals(204,post(mvc,"activation",activation).getStatus());
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=?",Integer.class,receipt.accountId()));
            assertEquals(400,post(mvc,"login",Map.of("email","native@example.invalid","password",f.password,"purpose","SYSTEM")).getStatus());
            String validLogin=JSON.writeValueAsString(Map.of("email","native@example.invalid","password",f.password));
            assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/courier-auth/login").secure(true).contentType("application/json").content(validLogin+"{}")).andReturn().getResponse().getStatus(),"ONE_JSON_ROOT_ONLY");
            assertEquals(400,mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/courier-auth/login").secure(true).contentType("application/json").content("{\"email\":\"a@example.invalid\",\"email\":\"b@example.invalid\",\"password\":\"synthetic-password-123\"}")).andReturn().getResponse().getStatus(),"DUPLICATE_MEMBER_REJECTED");
            var login=post(mvc,"login",Map.of("email","native@example.invalid","password",f.password));assertEquals(200,login.getStatus(),"COURIER_JSON_LOGIN");assertTrue(login.getHeaders("Set-Cookie").isEmpty());
            var body=JSON.readTree(login.getContentAsString());assertEquals(Set.of("accountId","accessToken","refreshToken","expiresAt","absoluteExpiresAt"),body.propertyNames());assertEquals(receipt.accountId().toString(),body.get("accountId").asString());
            String token=body.get("accessToken").asString(),refresh=body.get("refreshToken").asString();assertEquals(200,me(mvc,token).getStatus());
            assertEquals("COURIER",f.jdbc.queryForObject("SELECT audience FROM identity.auth_session WHERE account_id=?",String.class,receipt.accountId()));
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.csrf_binding WHERE audience='COURIER'",Integer.class));
            assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,receipt.accountId()));
            for(var purpose:List.of(IdentitySessionStorage.STAFF,IdentitySessionStorage.OPS,IdentitySessionStorage.PRICING,IdentitySessionStorage.SYSTEM))assertThrows(IdentityCommandFailure.class,()->f.sessions(purpose).loginIdentity(new IdentitySessionCommands.Login("native@example.invalid",f.password,UUID.randomUUID())));
            var claim=f.tokens.verify(token);for(String audience:List.of("argopost-local-pricing-staff","argopost-local-operations-staff","customer-browser","system-browser")){
                String wrong=PricingPublicationPostgresCases.tokens(audience,f.clock).issue(new IdentitySessionCommands.AccessGrant(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt()));assertEquals(401,me(mvc,wrong).getStatus());
            }
            var rotated=post(mvc,"refresh",Map.of("refreshToken",refresh));assertEquals(200,rotated.getStatus());var next=JSON.readTree(rotated.getContentAsString());assertNotEquals(refresh,next.get("refreshToken").asString());
            assertEquals(401,post(mvc,"refresh",Map.of("refreshToken",refresh)).getStatus());assertEquals(401,me(mvc,next.get("accessToken").asString()).getStatus());
            var again=JSON.readTree(post(mvc,"login",Map.of("email","native@example.invalid","password",f.password)).getContentAsString());assertEquals(204,post(mvc,"logout",Map.of("refreshToken",again.get("refreshToken").asString())).getStatus());assertEquals(401,me(mvc,again.get("accessToken").asString()).getStatus());
        }
    }
    void contextLifetimeActivityRollbackAndExpiry()throws Exception{
        var clock=new PricingPublicationPostgresCases.MutableClock();try(var f=new Fixture(clock)){
            f.active("context-native@example.invalid");try(var login=f.sessions(IdentitySessionStorage.COURIER).loginIdentity(new IdentitySessionCommands.Login("context-native@example.invalid",f.password,UUID.randomUUID()))){
                String token=f.tokens.issue(login.access());var admission=new JdbcCourierAdmission(f.source,encoded->{var c=f.tokens.verify(encoded);return new CustomerAccessVerifier.Claim(c.sessionId(),c.accountId(),c.authVersion(),c.issuedAt(),c.expiresAt());},(request,session)->{},clock);
                var escaped=admission.execute(token,UUID.randomUUID(),context->{admission.requireCurrent(context,TransactionSynchronizationManager.getResource(f.source));assertThrows(IdentityCommandFailure.class,()->admission.requireCurrent(context,new Object()));return context;});
                assertThrows(IdentityCommandFailure.class,()->admission.requireCurrent(escaped));assertThrows(IdentityCommandFailure.class,()->admission.requireCurrent(new CourierAdmission.Context(escaped.requestId(),escaped.sessionId(),escaped.actor())));
                var before=f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId());clock.advance(Duration.ofSeconds(5));
                assertThrows(IllegalStateException.class,()->admission.execute(token,UUID.randomUUID(),context->{admission.meaningfulAction(context);TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public void beforeCommit(boolean readOnly){throw new IllegalStateException("OWNED_LATE_ROLLBACK");}});return null;}));assertEquals(before,f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId()));
                admission.execute(token,UUID.randomUUID(),context->{admission.meaningfulAction(context);return null;});assertTrue(f.jdbc.queryForObject("SELECT last_activity_at FROM identity.auth_session WHERE id=?",java.sql.Timestamp.class,login.access().sessionId()).after(before));
                assertThrows(IdentityCommandFailure.class,()->admission.execute(token,UUID.randomUUID(),context->{org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){public int getOrder(){return org.springframework.core.Ordered.HIGHEST_PRECEDENCE;}public void beforeCommit(boolean readOnly){clock.advance(Duration.ofSeconds(901));}});return null;}));
            }
        }
    }
    void recoveryGenericPurposeAndRollback()throws Exception{
        try(var f=new Fixture()){
            UUID account=f.active("recovery-native@example.invalid");
            try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                var services=f.services(inbox);var mvc=MockMvcBuilders.standaloneSetup(new Object()).addFilters(services.guard()).build();
                var login=JSON.readTree(post(mvc,"login",Map.of("email","recovery-native@example.invalid","password",f.password)).getContentAsString());String old=login.get("accessToken").asString();
                var unknown=post(mvc,"recovery",Map.of("email","absent-native@example.invalid"));assertEquals(202,unknown.getStatus());assertTrue(unknown.getContentAsString().isEmpty());
                String rootEmail=f.jdbc.queryForObject("SELECT email FROM identity.user_account WHERE id=?",String.class,f.admin.rootAccount());assertEquals(202,post(mvc,"recovery",Map.of("email",rootEmail)).getStatus());assertFalse(services.recoveryDelivery().runOne());
                assertEquals(202,post(mvc,"recovery",Map.of("email","recovery-native@example.invalid")).getStatus());assertTrue(services.recoveryDelivery().runOne());assertFalse(services.delivery().runOne());
                String proof=f.invitation(inbox),nextPassword=PostgresTestcontainersSupport.password();var confirm=Map.of("token",proof,"password",nextPassword);
                UUID proofId;try(var parsed=CourierProofEnvelope.parse(proof)){proofId=parsed.proofId();}
                assertEquals(900L,f.jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM expires_at-created_at)::bigint FROM identity.action_proof WHERE id=?",Long.class,proofId));
                assertEquals(3,f.jdbc.queryForObject("SELECT format_version FROM identity.invitation_outbox WHERE proof_id=?",Integer.class,proofId));
                assertEquals(400,post(mvc,"activation",confirm).getStatus(),"RECOVERY_IS_NOT_INVITATION");
                long version=f.jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?",Long.class,account);
                f.admin.database().ownerExecute("ALTER TABLE identity.audit_entry ADD CONSTRAINT courier_injected_reset_audit CHECK(event_type<>'COURIER_PASSWORD_RESET') NOT VALID");
                try{assertEquals(503,post(mvc,"recovery/confirm",confirm).getStatus());}finally{f.admin.database().ownerExecute("ALTER TABLE identity.audit_entry DROP CONSTRAINT courier_injected_reset_audit");}
                assertEquals(version,f.jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?",Long.class,account));assertEquals(200,me(mvc,old).getStatus());assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.action_proof WHERE id=? AND consumed_at IS NOT NULL",Integer.class,proofId));
                assertEquals(204,post(mvc,"recovery/confirm",confirm).getStatus());assertEquals(204,post(mvc,"recovery/confirm",confirm).getStatus());assertEquals(409,post(mvc,"recovery/confirm",Map.of("token",proof,"password",PostgresTestcontainersSupport.password())).getStatus());
                assertEquals(401,me(mvc,old).getStatus());assertEquals(401,post(mvc,"refresh",Map.of("refreshToken",login.get("refreshToken").asString())).getStatus());assertEquals(401,post(mvc,"login",Map.of("email","recovery-native@example.invalid","password",f.password)).getStatus());assertEquals(200,post(mvc,"login",Map.of("email","recovery-native@example.invalid","password",nextPassword)).getStatus());
                assertEquals(version+1,f.jdbc.queryForObject("SELECT version FROM identity.user_account WHERE id=?",Long.class,account));assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.command_receipt WHERE proof_id=? AND operation='confirmCourierRecovery'",Integer.class,proofId));
                assertEquals(1,f.jdbc.queryForObject("SELECT count(*) FROM identity.audit_entry WHERE target_id=? AND event_type='COURIER_PASSWORD_RESET'",Integer.class,account));
            }
        }
    }
    void recoveryExpiryAndProofIsolation()throws Exception{
        var clock=new PricingPublicationPostgresCases.MutableClock();try(var f=new Fixture(clock)){
            UUID account=f.active("expiry-native@example.invalid");var recovery=new JdbcCourierRecovery(f.source,f.admin.protection(),clock);recovery.request("expiry-native@example.invalid",UUID.randomUUID());
            var worker=JdbcInvitationOutbox.courierRecovery(f.source,f.admin.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC());var lease=worker.claim().orElseThrow();
            try(var delivery=worker.open(lease)){
                byte[] raw=delivery.token().clone();try{
                    var p=f.jdbc.queryForObject("SELECT created_at,expires_at FROM identity.action_proof WHERE id=?",(r,n)->new com.elogistic.backend.identity.internal.domain.ActionProof(delivery.proofId(),account,com.elogistic.backend.identity.internal.domain.ActionProof.Purpose.RECOVERY,r.getTimestamp(1).toInstant(),r.getTimestamp(2).toInstant(),com.elogistic.backend.identity.internal.domain.ActionProof.State.AVAILABLE,null),delivery.proofId());
                    byte[] hash=f.jdbc.queryForObject("SELECT token_hash FROM identity.action_proof WHERE id=?",byte[].class,delivery.proofId());try{assertFalse(f.admin.protection().matches(p,"v1",raw,hash,clock.instant()));assertTrue(f.admin.protection().matchesCourierRecovery(p,"v1",raw,hash,clock.instant()));}finally{Arrays.fill(hash,(byte)0);}
                    clock.advance(Duration.ofSeconds(901));assertEquals(IdentityCommandFailure.Code.TOKEN_INVALID_OR_EXPIRED,assertThrows(IdentityCommandFailure.class,()->recovery.confirm(delivery.proofId(),raw,PostgresTestcontainersSupport.password(),UUID.randomUUID())).code());
                    assertEquals(0,f.jdbc.queryForObject("SELECT count(*) FROM identity.action_proof WHERE id=? AND consumed_at IS NOT NULL",Integer.class,delivery.proofId()));
                    assertThrows(org.springframework.dao.DataAccessException.class,()->f.jdbc.update("UPDATE identity.action_proof SET consumed_at=statement_timestamp() WHERE id=?",delivery.proofId()));
                }finally{Arrays.fill(raw,(byte)0);}
            }
        }
    }
    private static org.springframework.mock.web.MockHttpServletResponse post(MockMvc mvc,String path,Object body)throws Exception{return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/courier-auth/"+path).secure(true).contentType("application/json").content(JSON.writeValueAsString(body))).andReturn().getResponse();}
    private static org.springframework.mock.web.MockHttpServletResponse me(MockMvc mvc,String token)throws Exception{return mvc.perform(get("/api/v1/courier-auth/me").secure(true).header("Authorization","Bearer "+token)).andReturn().getResponse();}
}
