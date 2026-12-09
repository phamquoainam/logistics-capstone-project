package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Component authority checks on genuine Root invitation/session; no HTTP acceptance claim. */
final class WorkforceAdministrationPostgresCases {
    private final PostgreSQLContainer container;
    WorkforceAdministrationPostgresCases(PostgreSQLContainer container){this.container=container;}
    void genuineBrowserLifecycle()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Workforce browser acceptance"));WorkforceBrowserRuntime.run(source,fixture,password);
        }
    }
    void genuineHttpsInvitationAndNativeConsumer()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Workforce HTTPS acceptance"));
            WorkforceHttpsRuntime.run(source,fixture,password);
        }
    }
    void runtimeInvitationAtomicReplayAndDelivery()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned runtime Workforce invitation acceptance"));
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(op,request,session,present)->{},Clock.systemUTC());
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var a=login.access();UUID request=UUID.randomUUID();var claim=new CurrentSessionAdmission.Context(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt());
                CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return claim;};
                var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var commands=new JdbcWorkforceCommands(source,administration,fixture.protection());var queries=new JdbcWorkforceQueries(source,administration);
                assertTrue(administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(null,null,null,1))).items().isEmpty());
                UUID key=UUID.randomUUID();String email="runtime-courier@example.invalid";
                var input=new WorkforceCommands.Invitation("Synthetic runtime Courier",email,WorkforceCommands.Purpose.COURIER,"Accepted synthetic runtime invitation");
                var receipt=commands.invite(request,key,input);assertEquals("COMMITTED",receipt.outcome());assertFalse(receipt.replayed());assertEquals(1,receipt.committedVersion());
                var replay=commands.invite(request,key,input);assertTrue(replay.replayed());assertEquals(receipt.targetId(),replay.targetId());
                assertEquals(StaffAdministration.Code.IDEMPOTENCY_CONFLICT,assertThrows(StaffAdministration.Failure.class,()->commands.invite(request,key,new WorkforceCommands.Invitation(input.displayName(),email,input.purpose(),"Different reason"))).code());
                assertEquals(StaffAdministration.Code.IDENTITY_CONFLICT,assertThrows(StaffAdministration.Failure.class,()->commands.invite(request,UUID.randomUUID(),input)).code());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=?",Integer.class,receipt.targetId()));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.account_grant WHERE account_id=?",Integer.class,receipt.targetId()));
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.user_account WHERE id=? AND (email_verified OR password_hash IS NOT NULL)",Integer.class,receipt.targetId()));
                assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,assertThrows(StaffAdministration.Failure.class,()->commands.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(receipt.targetId(),1,"ACTIVE","Cannot activate a pending identity"))).code());
                var support=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic Support","runtime-support@example.invalid",WorkforceCommands.Purpose.SUPPORT,"Owned scope check"));
                var operations=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic Operations","runtime-ops@example.invalid",WorkforceCommands.Purpose.OPERATIONS,"Owned scope check"));
                var first=administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(null,null,null,1)));assertEquals(1,first.items().size());assertNotNull(first.nextCursor());
                var ids=new HashSet<UUID>();var page=first;do{for(var row:page.items()){assertFalse(row.maskedEmail().contains("runtime-"));assertEquals("PENDING_ACTIVATION",row.accountStatus());assertTrue(ids.add(row.accountId()));}String cursor=page.nextCursor();if(cursor==null)break;page=administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(null,null,cursor,1)));}while(true);assertEquals(3,ids.size());
                assertEquals(StaffAdministration.Code.VALIDATION_FAILED,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(WorkforceCommands.Purpose.COURIER,null,first.nextCursor(),1)))).code());
                var detail=administration.execute(request,null,c->queries.detail(c,receipt.targetId()));assertEquals(WorkforceCommands.Purpose.COURIER,detail.purpose());assertEquals(1,detail.version());
                assertEquals(receipt.targetId(),administration.execute(request,null,c->queries.receipt(c,key)).targetId());
                assertEquals(StaffAdministration.Code.RESOURCE_NOT_FOUND,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.detail(c,fixture.rootAccount()))).code());
                assertEquals(StaffAdministration.Code.RESOURCE_NOT_FOUND,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.receipt(c,UUID.randomUUID()))).code());
                // Runtime has no operator membership or raw evidence write/disclosure privilege.
                assertFalse(jdbc.queryForObject("SELECT pg_has_role(current_user,'elogistics_local_courier_operator','MEMBER')",Boolean.class));
                assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT count(*) FROM identity.workforce_command_receipt",Integer.class));
                db.ownerExecute("CREATE FUNCTION identity.reject_workforce_audit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_AUDIT_FAILURE'; END $$; SET ROLE identity_staff_writer; CREATE TRIGGER reject_workforce_audit_test BEFORE INSERT ON identity.workforce_audit FOR EACH ROW EXECUTE FUNCTION identity.reject_workforce_audit_test()");
                try{
                    assertEquals(StaffAdministration.Code.SERVICE_UNAVAILABLE,assertThrows(StaffAdministration.Failure.class,()->commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Rollback target","runtime-rollback@example.invalid",WorkforceCommands.Purpose.OPERATIONS,"Owned rollback test"))).code());
                    assertEquals(StaffAdministration.Code.SERVICE_UNAVAILABLE,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(null,null,null,20)))).code());
                }
                finally{db.ownerExecute("SET ROLE identity_staff_writer; DROP TRIGGER reject_workforce_audit_test ON identity.workforce_audit; SET ROLE "+db.owner()+"; DROP FUNCTION identity.reject_workforce_audit_test()");}
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.user_account WHERE email='runtime-rollback@example.invalid'",Integer.class));
                try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                    var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"courier-sender@example.invalid",Set.of("example.invalid"),"https://courier.example.invalid",true),Clock.systemUTC());
                    var worker=StaffInvitationDeliveryWorker.courier(JdbcInvitationOutbox.courier(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC()),transport,()->true);
                    assertTrue(worker.runOne());assertFalse(worker.runOne());
                    var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));
                    var match=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"WORKFORCE_COURIER_SMTP_PROOF_REQUIRED");
                    try(var proof=CourierProofEnvelope.parse(match.group())){byte[] raw=proof.verifier();try{JdbcStaffInvitationActivation.courier(source,fixture.protection(),Clock.systemUTC()).accept(proof.proofId(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
                    var courier=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(op,id,session,present)->{},Clock.systemUTC());
                    try(var nativeLogin=courier.loginIdentity(new IdentitySessionCommands.Login(email,password,UUID.randomUUID()))){assertEquals(receipt.targetId(),nativeLogin.access().accountId());}
                    UUID disableKey=UUID.randomUUID();var disable=new WorkforceCommands.StateChange(receipt.targetId(),2,"DISABLED","Owned verified Staff suspension");
                    // Fail at physical commit, after account/version/session/receipt changes have run.
                    db.ownerExecute("CREATE FUNCTION identity.reject_workforce_commit_test() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'SYNTHETIC_DEFERRED_FAILURE'; END $$; SET ROLE identity_staff_writer; CREATE CONSTRAINT TRIGGER reject_workforce_commit_test AFTER INSERT ON identity.workforce_account_change DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION identity.reject_workforce_commit_test()");
                    try{assertThrows(RuntimeException.class,()->commands.state(request,disableKey,disable));}
                    finally{db.ownerExecute("SET ROLE identity_staff_writer; DROP TRIGGER reject_workforce_commit_test ON identity.workforce_account_change; SET ROLE "+db.owner()+"; DROP FUNCTION identity.reject_workforce_commit_test()");}
                    assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,receipt.targetId()));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,receipt.targetId()));
                    assertEquals(StaffAdministration.Code.RESOURCE_NOT_FOUND,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.receipt(c,disableKey))).code());
                    var disabled=commands.state(request,disableKey,disable);assertEquals(3,disabled.committedVersion());assertTrue(commands.state(request,disableKey,disable).replayed());
                    assertEquals("DISABLED",administration.execute(request,null,c->queries.detail(c,receipt.targetId())).accountStatus());assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,receipt.targetId()));
                    assertThrows(IdentityCommandFailure.class,()->courier.loginIdentity(new IdentitySessionCommands.Login(email,password,UUID.randomUUID())));
                    assertEquals(StaffAdministration.Code.PRECONDITION_STALE,assertThrows(StaffAdministration.Failure.class,()->commands.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(receipt.targetId(),2,"ACTIVE","Stale command"))).code());
                    assertEquals(4,commands.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(receipt.targetId(),3,"ACTIVE","Owned verified reactivation")).committedVersion());
                    try(var current=courier.loginIdentity(new IdentitySessionCommands.Login(email,password,UUID.randomUUID()))){assertEquals(4,current.access().authVersion());}
                    assertTrue(commands.invite(request,key,input).replayed()); // Original receipt remains immutable after activation.
                    assertEquals(StaffAdministration.Code.VALIDATION_FAILED,assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,c->queries.list(c,new WorkforceQueries.Query(null,null,first.nextCursor(),1)))).code());
                }
                UUID previousProof=jdbc.queryForObject("SELECT id FROM identity.action_proof WHERE account_id=? AND purpose='STAFF_INV'",UUID.class,support.targetId());UUID resendKey=UUID.randomUUID();
                var resend=new WorkforceCommands.InvitationDisposition(support.targetId(),1,"RESEND","Owned replacement invitation");assertEquals(1,commands.disposition(request,resendKey,resend).committedVersion());assertTrue(commands.disposition(request,resendKey,resend).replayed());
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.action_proof WHERE id=? AND revoked_at IS NOT NULL",Integer.class,previousProof));
                assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND status='PENDING'",Integer.class,support.targetId()));
                UUID cancelKey=UUID.randomUUID();var cancel=new WorkforceCommands.InvitationDisposition(operations.targetId(),1,"CANCEL","Owned pending invitation cancellation");assertEquals(2,commands.disposition(request,cancelKey,cancel).committedVersion());assertTrue(commands.disposition(request,cancelKey,cancel).replayed());
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.invitation_outbox WHERE account_id=? AND status IN('PENDING','LEASED')",Integer.class,operations.targetId()));
                assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,assertThrows(StaffAdministration.Failure.class,()->commands.state(request,UUID.randomUUID(),new WorkforceCommands.StateChange(operations.targetId(),2,"ACTIVE","Cancellation cannot bypass verification"))).code());
                assertEquals(StaffAdministration.Code.PRECONDITION_STALE,assertThrows(StaffAdministration.Failure.class,()->commands.disposition(request,UUID.randomUUID(),cancel)).code());
                try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                    var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"staff-sender@example.invalid",Set.of("example.invalid"),"https://staff.example.invalid",true),Clock.systemUTC());
                    var worker=new StaffInvitationDeliveryWorker(new JdbcInvitationOutbox(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC(),com.elogistic.backend.identity.internal.domain.ActionProof.Purpose.STAFF_INV),transport,()->true);assertTrue(worker.runOne());assertFalse(worker.runOne());
                    var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));var proof=java.util.regex.Pattern.compile("/staff/activate#proofId=([a-f0-9-]{36})&token=([A-Za-z0-9_-]{43})").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(proof.find(),"WORKFORCE_RESENT_SUPPORT_SMTP_PROOF_REQUIRED");assertNotEquals(previousProof,UUID.fromString(proof.group(1)));
                    byte[] raw=proof.group(2).getBytes(java.nio.charset.StandardCharsets.US_ASCII);try{new JdbcStaffInvitationActivation(source,fixture.protection(),Clock.systemUTC()).accept(UUID.fromString(proof.group(1)),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}
                    assertEquals("ACTIVE",administration.execute(request,null,c->queries.detail(c,support.targetId())).accountStatus());
                    assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,assertThrows(StaffAdministration.Failure.class,()->commands.disposition(request,UUID.randomUUID(),new WorkforceCommands.InvitationDisposition(support.targetId(),2,"CANCEL","Cannot cancel verified identity"))).code());
                }
                byte[] refresh=login.refreshToken();try(var logout=new IdentitySessionCommands.Token(refresh,UUID.randomUUID())){sessions.logoutIdentity(logout);}finally{Arrays.fill(refresh,(byte)0);}
                assertThrows(StaffAdministration.Failure.class,()->commands.invite(request,key,input));
            }
        }
    }
    void currentSystemContext()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();
            DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned Workforce authority acceptance"));fixture.staffOperator();
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(op,request,session,present)->{},Clock.systemUTC());
            String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var access=login.access();UUID request=UUID.randomUUID();var claim=new CurrentSessionAdmission.Context(access.sessionId(),access.accountId(),access.authVersion(),access.issuedAt(),access.expiresAt());
                CurrentSessionAdmission requests=(operation,id)->{if(operation!=CurrentSessionAdmission.Operation.CURRENT_SESSION||!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return claim;};
                var clock=new PricingPublicationPostgresCases.MutableClock();var administration=new JdbcStaffAdministration(source,requests,clock,"TEST");
                var escaped=administration.execute(request,null,context->{
                    assertEquals(fixture.rootAccount(),context.actorId());assertEquals(realm,context.realmId());assertEquals("TEST",context.environment());
                    administration.requireCurrent(context,TransactionSynchronizationManager.getResource(source));assertThrows(StaffAdministration.Failure.class,()->administration.requireCurrent(context,new Object()));return context;
                });
                assertThrows(StaffAdministration.Failure.class,escaped::actorId);
                assertThrows(IdentityCommandFailure.class,()->administration.execute(UUID.randomUUID(),null,context->null));
                db.ownerExecute("CREATE TABLE identity.workforce_authority_marker(id INTEGER PRIMARY KEY); GRANT SELECT,INSERT ON identity.workforce_authority_marker TO "+db.runtime());
                var expired=assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,null,context->{
                    jdbc.update("INSERT INTO identity.workforce_authority_marker VALUES(1)");
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public int getOrder(){return org.springframework.core.Ordered.HIGHEST_PRECEDENCE;}public void beforeCommit(boolean readOnly){clock.advance(Duration.ofSeconds(901));}});return null;
                }));
                assertEquals(StaffAdministration.Code.SESSION_INVALID,expired.code());assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.workforce_authority_marker",Integer.class));
            }
        }
    }
}
