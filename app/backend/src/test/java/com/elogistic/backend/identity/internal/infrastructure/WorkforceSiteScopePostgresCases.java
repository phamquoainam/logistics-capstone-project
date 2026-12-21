package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.testsupport.ReviewedMigrationBaseline;
import com.elogistic.backend.identity.api.*;
import com.elogistic.backend.identity.internal.application.IdentitySessions;
import com.elogistic.backend.identity.internal.application.port.*;
import com.elogistic.backend.dispatch.api.*;
import com.elogistic.backend.dispatch.internal.infrastructure.*;
import com.elogistic.backend.testsupport.PostgresTestcontainersSupport;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Genuine owning producers and physical PG transaction. HTTP/UI acceptance is a separate case. */
final class WorkforceSiteScopePostgresCases {
    private final PostgreSQLContainer container;
    WorkforceSiteScopePostgresCases(PostgreSQLContainer container){this.container=container;}
    void v52UpgradePreservesCourierEvidenceAndNarrowAcl()throws Exception{
        var nativeCases=new CourierNativePostgresCases(container);
        try(var f=nativeCases.new Fixture(Clock.systemUTC(),"52")){
            UUID account=f.active("before-workforce@example.invalid");var courier=f.sessions(IdentitySessionStorage.COURIER);
            try(var login=courier.loginIdentity(new IdentitySessionCommands.Login("before-workforce@example.invalid",f.password,UUID.randomUUID()))){
                var old=f.admin.database().flyway("52");var sums=Arrays.stream(old.info().applied()).map(m->m.getVersion()+":"+m.getChecksum()).toList();
                // Forward scripts through frozen V79 without changing historical Courier evidence.
                assertEquals(ReviewedMigrationBaseline.pendingAfter("52"),f.admin.database().flyway("latest").migrate().migrationsExecuted);assertTrue(f.admin.database().flyway("latest").validateWithResult().validationSuccessful);
                assertEquals(sums,Arrays.stream(f.admin.database().flyway("latest").info().applied()).limit(sums.size()).map(m->m.getVersion()+":"+m.getChecksum()).toList());assertEquals(2,f.jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,account));
                byte[] raw=login.refreshToken();try(var command=new IdentitySessionCommands.Token(raw,UUID.randomUUID());var refreshed=courier.refreshIdentity(command)){assertEquals(account,refreshed.access().accountId());assertEquals(2,refreshed.access().authVersion());}finally{Arrays.fill(raw,(byte)0);}
                assertFalse(f.jdbc.queryForObject("SELECT has_function_privilege(current_user,'identity.seal_workforce_site_change(uuid,uuid,uuid,uuid,uuid,bigint)','EXECUTE')",Boolean.class));
                assertFalse(f.jdbc.queryForObject("SELECT pg_has_role(current_user,'identity_staff_writer','MEMBER') OR pg_has_role(current_user,'dispatch_network_writer','MEMBER')",Boolean.class));
                assertThrows(org.springframework.dao.DataAccessException.class,()->f.jdbc.queryForObject("SELECT dispatch.revoke_workforce_site(?,?,?,?,?,1)",Object.class,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),account,UUID.randomUUID()));
            }
        }
    }
    private static WorkforceSiteAssignments.Access access(StaffAdministration.Context c,WorkforceCommands.ScopePlan plan){return new WorkforceSiteAssignments.Access(){
        public UUID actorId(){return c.actorId();}public UUID realmId(){return c.realmId();}public UUID operationId(){return plan.receipt().operationId();}
        public UUID accountId(){return plan.receipt().targetId();}public UUID assignmentId(){return plan.assignmentId();}public String purpose(){return plan.purpose().name();}public String environment(){return c.environment();}
        public void requireCurrent(Object resource){plan.requireCurrent(resource);}
    };}
    static UUID site(DataSource operator)throws Exception{
        return site(operator,List.of("SITE_READ","STATION_INTAKE"));
    }
    static UUID receivingStation(DataSource operator)throws Exception{
        return site(operator,List.of("SITE_READ","LINEHAUL_RECEIVING"));
    }
    private static UUID site(DataSource operator,List<String> capabilities)throws Exception{
        var input=new HashMap<String,Object>();input.put("code","SIM-DROP-A1");input.put("type","STATION");input.put("name","Synthetic workforce Station");input.put("locationText","Owned isolated Station fixture");input.put("areaCode","SIM-A1");input.put("latitude",null);input.put("longitude",null);input.put("timezone","Asia/Ho_Chi_Minh");input.put("operatingHours",Map.of());input.put("state","ACTIVE");input.put("capabilities",capabilities);input.put("effectiveFrom",null);input.put("effectiveTo",null);input.put("environment","TEST");input.put("provenance","SIMULATION");
        try(var connection=operator.getConnection();var q=connection.prepareStatement("SELECT * FROM dispatch.configure_local_carrier_site(?,NULL,0,?::jsonb,?)")){q.setObject(1,UUID.randomUUID());q.setString(2,JsonMapper.builder().build().writeValueAsString(input));q.setString(3,"Owned workforce scope fixture");try(var row=q.executeQuery()){assertTrue(row.next());return row.getObject(1,UUID.class);}}
    }
    void grantRevokeAndNativeReadAreAtomic()throws Exception{
        UUID realm=UUID.randomUUID();String password=PostgresTestcontainersSupport.password();
        try(var fixture=new AdminOnboardingPostgresFixture(container,realm,false)){
            var db=fixture.database();db.flyway("latest",realm).migrate();fixture.staffOperator();DataSource source=new DriverManagerDataSource(db.url(),db.runtime(),db.runtimePassword());var jdbc=new JdbcTemplate(source);
            try(var pending=fixture.pendingToken(fixture.rootAccount())){byte[] raw=pending.token();try{new LocalAdminInvitationActivation(source,fixture.protection(),Clock.systemUTC(),"TEST",true).accept(pending.proof(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
            fixture.roots().activate(new LocalRealmBootstrapProvisioner.OfflineRealmCommand(UUID.randomUUID(),realm,"Owned workforce site scope acceptance"));UUID station=site(fixture.operationsTestOperator());
            var sessions=new IdentitySessions(new JdbcIdentitySessionStore(source),new ProtectedSessionCredentials(),(op,id,session,present)->{},Clock.systemUTC());String username=jdbc.queryForObject("SELECT username FROM identity.user_account WHERE id=?",String.class,fixture.rootAccount());
            try(var login=sessions.loginIdentity(new IdentitySessionCommands.Login(username,password,UUID.randomUUID()))){
                var claim=login.access();UUID request=UUID.randomUUID();CurrentSessionAdmission requests=(operation,id)->{if(!request.equals(id))throw new IdentityCommandFailure(IdentityCommandFailure.Code.SESSION_INVALID);return new CurrentSessionAdmission.Context(claim.sessionId(),claim.accountId(),claim.authVersion(),claim.issuedAt(),claim.expiresAt());};
                var administration=new JdbcStaffAdministration(source,requests,Clock.systemUTC(),"TEST");var commands=new JdbcWorkforceCommands(source,administration,fixture.protection());var assignments=new JdbcWorkforceSiteAssignments(source);
                var invited=commands.invite(request,UUID.randomUUID(),new WorkforceCommands.Invitation("Synthetic scoped Courier","scoped-courier@example.invalid",WorkforceCommands.Purpose.COURIER,"Owned scope verification"));
                try(var inbox=new CustomerSmtpTestInbox(1,false,false,250,null)){
                    var transport=new SmtpCustomerDelivery(new SmtpCustomerDelivery.Settings("127.0.0.1",inbox.port(),SmtpCustomerDelivery.Mode.TEST_LOOPBACK,null,null,"courier-sender@example.invalid",Set.of("example.invalid"),"https://courier.example.invalid",true),Clock.systemUTC());
                    assertTrue(StaffInvitationDeliveryWorker.courier(JdbcInvitationOutbox.courier(source,fixture.protection(),new JdbcInvitationOutbox.Policy(3,Duration.ofSeconds(30),Duration.ofSeconds(2)),Clock.systemUTC()),transport,()->true).runOne());
                    var mail=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new Properties()),new java.io.ByteArrayInputStream(inbox.received().getLast()));var match=java.util.regex.Pattern.compile("v1\\.[a-f0-9-]{36}\\.[A-Za-z0-9_-]{43}").matcher(CustomerSmtpTestInbox.plainText(mail));assertTrue(match.find(),"WORKFORCE_SCOPE_SMTP_PROOF_REQUIRED");
                    try(var proof=CourierProofEnvelope.parse(match.group())){byte[] raw=proof.verifier();try{JdbcStaffInvitationActivation.courier(source,fixture.protection(),Clock.systemUTC()).accept(proof.proofId(),raw,password,UUID.randomUUID(),UUID.randomUUID());}finally{Arrays.fill(raw,(byte)0);}}
                }
                var courier=IdentitySessions.staff(new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER),new ProtectedSessionCredentials(),(op,id,session,present)->{},Clock.systemUTC());
                try(var oldLogin=courier.loginIdentity(new IdentitySessionCommands.Login("scoped-courier@example.invalid",password,UUID.randomUUID()))){
                    Instant from=Instant.now().truncatedTo(ChronoUnit.MICROS);var input=new WorkforceCommands.ScopeMutation(invited.targetId(),2,"GRANT_SITE",station,null,"SITE_READ",from,from.plusSeconds(3600),"Owned current Courier site scope");UUID key=UUID.randomUUID();
                    assertThrows(RuntimeException.class,()->administration.execute(request,invited.targetId(),c->commands.prepareScope(c,key,input).receipt()));
                    assertEquals(2,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,invited.targetId()));assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,invited.targetId()));
                    assertThrows(org.springframework.dao.DataAccessException.class,()->jdbc.queryForObject("SELECT identity.seal_workforce_site_change(?,?,?,?,?,1)",Object.class,fixture.rootAccount(),realm,key,invited.targetId(),UUID.randomUUID()));
                    UUID assignment=administration.execute(request,invited.targetId(),c->{var plan=commands.prepareScope(c,key,input);var result=assignments.grant(access(c,plan),new WorkforceSiteAssignments.GrantInput(station,"SITE_READ",from,from.plusSeconds(3600)));assertEquals(1,result.version());assertEquals(3,plan.receipt().committedVersion());return result.id();});
                    assertTrue(administration.execute(request,invited.targetId(),c->commands.prepareScope(c,key,input).receipt()).replayed());
                    assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE account_id=? AND revoked_at IS NULL",Integer.class,invited.targetId()));
                    var denied=assertThrows(StaffAdministration.Failure.class,()->administration.execute(request,invited.targetId(),c->commands.prepareScope(c,UUID.randomUUID(),new WorkforceCommands.ScopeMutation(invited.targetId(),3,"GRANT_SITE",station,null,"STATION_INTAKE",from,from.plusSeconds(3600),"Courier cannot acquire intake authority"))));assertEquals(StaffAdministration.Code.INVALID_ACCOUNT_STATE,denied.code());
                    assertEquals(IdentityCommandFailure.Code.SESSION_INVALID,assertThrows(IdentityCommandFailure.class,
                            ()->DeliveryAssignmentNativePostgresCases.onwardCourier(source,invited.targetId(),oldLogin.access())).code());
                    try(var current=CurrentLegCommandPostgresCases.deliveryLogin(source,IdentitySessionStorage.COURIER,
                            new CourierNativeHttpsHost.Credentials("scoped-courier@example.invalid",password),
                            new CurrentLegCommandPostgresCases.NextLegClock(source,java.time.ZoneOffset.UTC))){
                        assertNotEquals(oldLogin.access().sessionId(),current.access().sessionId());
                        assertEquals(3,current.access().authVersion());
                        DeliveryAssignmentNativePostgresCases.onwardCourier(source,invited.targetId(),current.access());
                        var a=current.access();var admission=new JdbcCourierAdmission(source,encoded->new CustomerAccessVerifier.Claim(a.sessionId(),a.accountId(),a.authVersion(),a.issuedAt(),a.expiresAt()),(id,session)->{},Clock.systemUTC());var reader=new JdbcCourierSites(source,Clock.systemUTC());
                        var own=admission.execute("component-issued-access",UUID.randomUUID(),c->reader.current(new CourierSites.Access(){public UUID accountId(){admission.requireCurrent(c);return c.actor().accountId();}public void requireCurrent(Object resource){admission.requireCurrent(c,resource);}}));assertEquals(List.of(station),own.stream().map(CourierSites.Site::id).toList());
                        var revoke=new WorkforceCommands.ScopeMutation(invited.targetId(),1,"REVOKE_SITE",null,assignment,null,null,null,"Owned site permission revocation");UUID revokeKey=UUID.randomUUID();
                        administration.execute(request,invited.targetId(),c->{var plan=commands.prepareScope(c,revokeKey,revoke);assertEquals(2,assignments.revoke(access(c,plan),1).version());return plan.receipt();});
                        assertThrows(IdentityCommandFailure.class,()->admission.execute("component-issued-access",UUID.randomUUID(),c->c.actor()));
                        assertTrue(administration.execute(request,invited.targetId(),c->commands.prepareScope(c,revokeKey,revoke).receipt()).replayed());
                    }
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM dispatch.operational_site_assignment WHERE id=? AND state='REVOKED' AND version=2",Integer.class,assignment));assertEquals(4,jdbc.queryForObject("SELECT auth_version FROM identity.user_account WHERE id=?",Integer.class,invited.targetId()));
                }
            }
        }
    }
}
